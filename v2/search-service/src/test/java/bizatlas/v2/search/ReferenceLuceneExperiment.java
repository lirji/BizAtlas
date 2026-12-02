package bizatlas.v2.search;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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
    private static final int RESULTS = 6;
    private static final Sort ORDER = new Sort(SortField.FIELD_SCORE, new SortField(KEY, SortField.Type.STRING));

    private ReferenceLuceneExperiment() {}

    /** 从受控评估器读取同一全文和原问题；预定证据由外部评分，不参与索引和查询构造。 */
    public static void main(String[] args) throws IOException {
        var json = new ObjectMapper();
        var input = json.readValue(System.in, Input.class);
        try (var analyzer = new SmartChineseAnalyzer(); var directory = new ByteBuffersDirectory()) {
            try (var writer = new IndexWriter(directory, new IndexWriterConfig(analyzer))) {
                for (var card : input.documents()) {
                    String reference = card.knowledgeId() + "@" + card.version();
                    var document = new Document();
                    document.add(new StoredField(KEY, reference));
                    document.add(new SortedDocValuesField(KEY, new BytesRef(reference)));
                    document.add(new TextField(TITLE, card.title(), Field.Store.NO));
                    document.add(new TextField(TEXT, card.indexedText(), Field.Store.NO));
                    writer.addDocument(document);
                }
            }
            try (var reader = DirectoryReader.open(directory)) {
                var searcher = new IndexSearcher(reader);
                var builder = new QueryBuilder(analyzer);
                var rows = new ArrayList<Result>();
                for (var question : input.queries()) {
                    Query baseline = multiField(builder, question.text(), 0);
                    // 比较提高分词覆盖率能否减少只抓到个别高频用语的相邻场景。
                    Query coverage = multiField(builder, question.text(), 0.25f);
                    rows.add(new Result(question.id(), tokens(analyzer, question.text()),
                            Map.of("luceneBm25", rank(searcher, baseline), "luceneCoverage", rank(searcher, coverage))));
                }
                json.writeValue(System.out, rows);
            }
        }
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

    private static List<Token> tokens(SmartChineseAnalyzer analyzer, String question) throws IOException {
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

    private static Ranking rank(IndexSearcher searcher, Query query) throws IOException {
        long started = System.nanoTime();
        var hits = new ArrayList<String>();
        var stored = searcher.storedFields();
        for (var hit : searcher.search(query, RESULTS, ORDER).scoreDocs) {
            hits.add(stored.document(hit.doc).get(KEY));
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
