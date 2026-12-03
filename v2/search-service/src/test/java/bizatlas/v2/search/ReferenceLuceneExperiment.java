package bizatlas.v2.search;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.cjk.CJKAnalyzer;
import org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.Sort;
import org.apache.lucene.search.SortField;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.QueryBuilder;
import tools.jackson.databind.ObjectMapper;

/** 对已核摘要的固定全文快照执行独立 Lucene 实验，不装载 HTTP 服务或写回任何索引。 */
public final class ReferenceLuceneExperiment {
    private static final String KEY = "reference";
    private static final String TITLE = "title";
    private static final String TEXT = "indexedText";
    private static final float TITLE_WEIGHT = 3;
    private static final int DEFAULT_RESULTS = 6;
    private static final int MAX_RESULTS = 75;
    private static final int PASSAGE_SIZE = 320;
    private static final int PASSAGE_STRIDE = 240;
    private static final int MAX_PASSAGES_PER_CARD = 128;
    private static final Sort ORDER = new Sort(SortField.FIELD_SCORE, new SortField(KEY, SortField.Type.STRING));

    private ReferenceLuceneExperiment() {}

    /** 从受控评估器读取同一全文和原问题；预定证据由外部评分，不参与索引和查询构造。 */
    public static void main(String[] args) throws IOException {
        int limit = args.length == 0 ? DEFAULT_RESULTS : Integer.parseInt(args[0]);
        boolean passages = args.length == 2 && "passages".equals(args[1]);
        if ((args.length > 1 && !passages) || limit < DEFAULT_RESULTS || limit > MAX_RESULTS) {
            throw new IllegalArgumentException("独立检索评估的候选窗口超出范围");
        }
        var json = new ObjectMapper();
        var input = json.readValue(System.in, Input.class);
        var ranks = new ArrayList<Map<String, Ranking>>();
        for (var question : input.queries()) {
            ranks.add(new LinkedHashMap<>());
        }
        try (var analyzer = new SmartChineseAnalyzer()) {
            var tokenRows = new ArrayList<List<Token>>();
            for (var question : input.queries()) {
                tokenRows.add(tokens(analyzer, question.text()));
            }
            evaluate(input, analyzer, limit, false, ranks);
            if (passages) {
                try (var cjk = new CJKAnalyzer()) {
                    evaluate(input, cjk, limit, true, ranks);
                }
            }
            var rows = new ArrayList<Result>();
            for (int i = 0; i < input.queries().size(); i++) {
                rows.add(new Result(input.queries().get(i).id(), tokenRows.get(i), ranks.get(i)));
            }
            json.writeValue(System.out, rows);
        }
    }

    private static void evaluate(Input input, Analyzer analyzer, int limit, boolean passages,
                                 List<Map<String, Ranking>> ranks) throws IOException {
        try (var directory = new ByteBuffersDirectory()) {
            int maxDocumentsPerCard = 1;
            try (var writer = new IndexWriter(directory, new IndexWriterConfig(analyzer))) {
                for (var card : input.documents()) {
                    maxDocumentsPerCard = Math.max(maxDocumentsPerCard, writeCard(writer, card, passages));
                }
            }
            try (var reader = DirectoryReader.open(directory)) {
                var searcher = new IndexSearcher(reader);
                var builder = new QueryBuilder(analyzer);
                for (int i = 0; i < input.queries().size(); i++) {
                    String question = input.queries().get(i).text();
                    var row = ranks.get(i);
                    if (passages) {
                        row.put("lucenePassageCjk", rank(searcher, multiField(builder, question, 0), limit, maxDocumentsPerCard));
                    } else {
                        row.put("luceneBm25", rank(searcher, multiField(builder, question, 0), limit, 1));
                        // 比较提高分词覆盖率能否减少只抓到个别高频用语的相邻场景。
                        row.put("luceneCoverage", rank(searcher, multiField(builder, question, 0.25f), limit, 1));
                    }
                }
            }
        }
    }

    private static int writeCard(IndexWriter writer, Card card, boolean passages) throws IOException {
        String reference = card.knowledgeId() + "@" + card.version();
        if (!passages) {
            writer.addDocument(indexedDocument(reference, card.title(), card.indexedText()));
            return 1;
        }
        // 相邻段落重叠以保留跨边界词项。按 Unicode 码点截段，避免拆开代理对。
        int[] text = card.indexedText().codePoints().toArray();
        int count = 1 + Math.ceilDiv(Math.max(0, text.length - PASSAGE_SIZE), PASSAGE_STRIDE);
        if (count > MAX_PASSAGES_PER_CARD) {
            throw new IOException("精确卡片正文超出段落评估预算");
        }
        for (int part = 0; part < count; part++) {
            int start = part * PASSAGE_STRIDE;
            int end = Math.min(start + PASSAGE_SIZE, text.length);
            writer.addDocument(indexedDocument(reference, card.title(), new String(text, start, end - start)));
        }
        return count;
    }

    private static Document indexedDocument(String reference, String title, String text) {
        var document = new Document();
        document.add(new StoredField(KEY, reference));
        document.add(new SortedDocValuesField(KEY, new BytesRef(reference)));
        document.add(new TextField(TITLE, title, Field.Store.NO));
        document.add(new TextField(TEXT, text, Field.Store.NO));
        return document;
    }

    private static Query multiField(QueryBuilder builder, String question, float minimumCoverage) {
        var clauses = new ArrayList<Query>();
        var title = builder.createMinShouldMatchQuery(TITLE, question, minimumCoverage);
        var text = builder.createMinShouldMatchQuery(TEXT, question, minimumCoverage);
        if (title != null) {
            clauses.add(new BoostQuery(title, TITLE_WEIGHT));
        }
        if (text != null) {
            clauses.add(text);
        }
        return new DisjunctionMaxQuery(clauses, 0);
    }

    private static List<Token> tokens(Analyzer analyzer, String question) throws IOException {
        try (var stream = analyzer.tokenStream(TEXT, question)) {
            var term = stream.addAttribute(CharTermAttribute.class);
            var position = stream.addAttribute(PositionIncrementAttribute.class);
            var tokens = new ArrayList<Token>();
            stream.reset();
            while (stream.incrementToken()) {
                tokens.add(new Token(term.toString(), position.getPositionIncrement()));
            }
            stream.end();
            return List.copyOf(tokens);
        }
    }

    private static Ranking rank(IndexSearcher searcher, Query query, int limit, int maxDocumentsPerCard) throws IOException {
        long started = System.nanoTime();
        var hits = new LinkedHashSet<String>();
        var stored = searcher.storedFields();
        // 保留每张卡得分最高的段落。乘以每卡最大段数，避免热门卡占满结果窗口。
        for (var hit : searcher.search(query, limit * maxDocumentsPerCard, ORDER).scoreDocs) {
            hits.add(stored.document(hit.doc).get(KEY));
            if (hits.size() == limit) {
                break;
            }
        }
        return new Ranking(List.copyOf(hits), (System.nanoTime() - started) / 1_000_000.0);
    }

    record Card(String knowledgeId, long version, String title, String indexedText) {}
    record Question(String id, String text) {}
    record Input(List<Card> documents, List<Question> queries) {}
    record Token(String value, int positionIncrement) {}
    record Ranking(List<String> references, double millis) {}
    record Result(String id, List<Token> tokens, Map<String, Ranking> rankings) {}
}
