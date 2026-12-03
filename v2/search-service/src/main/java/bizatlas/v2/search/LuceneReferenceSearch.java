package bizatlas.v2.search;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.queryparser.classic.MultiFieldQueryParser;
import org.apache.lucene.queryparser.classic.ParseException;
import org.apache.lucene.queryparser.classic.QueryParser;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Sort;
import org.apache.lucene.search.SortField;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.util.BytesRef;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** 用本机 SmartCN 和 BM25 建立同一快照的检索参考，先验证中文召回和稳定顺序。 */
@Component
@ConditionalOnProperty(prefix = "bizatlas.search", name = "provider", havingValue = "lucene", matchIfMissing = true)
class LuceneReferenceSearch implements SearchProvider, AutoCloseable {
    private static final String KEY = "moduleKey";
    private static final String TITLE = "title";
    private static final String SUMMARY = "summary";
    private static final String TOPIC = "topic";
    private static final Sort ORDER = new Sort(SortField.FIELD_SCORE, new SortField(KEY, SortField.Type.STRING));

    private final SmartChineseAnalyzer analyzer = new SmartChineseAnalyzer();
    private final ByteBuffersDirectory directory = new ByteBuffersDirectory();
    private final DirectoryReader reader;
    private final IndexSearcher searcher;

    LuceneReferenceSearch(SearchSnapshot snapshot) throws IOException {
        try (var writer = new IndexWriter(directory, new IndexWriterConfig(analyzer))) {
            for (var module : snapshot.modules()) {
                var document = new Document();
                document.add(new StringField(KEY, module.key(), Field.Store.YES));
                // 相同分数按稳定模块键排序，避免重建索引后候选顺序随文档内部编号变化。
                document.add(new SortedDocValuesField(KEY, new BytesRef(module.key())));
                document.add(new StringField(TOPIC, module.topic(), Field.Store.NO));
                document.add(new TextField(TITLE, module.title(), Field.Store.NO));
                document.add(new TextField(SUMMARY, module.summary(), Field.Store.NO));
                writer.addDocument(document);
            }
        }
        reader = DirectoryReader.open(directory);
        searcher = new IndexSearcher(reader);
    }

    /** 类查询使用自然语言；按专题过滤，分数相同时按稳定键排序。 */
    @Override
    public List<String> findModuleKeys(String text, String topic, int limit, String callerToken,
                                       boolean externalEmbeddingAllowed) throws IOException {
        var parser = new MultiFieldQueryParser(new String[]{TITLE, SUMMARY}, analyzer, Map.of(TITLE, 3f));
        var query = new BooleanQuery.Builder();
        try {
            query.add(parser.parse(QueryParser.escape(text)), BooleanClause.Occur.MUST);
        } catch (ParseException punctuationOnly) {
            return List.of();
        }
        if (topic != null) {
            query.add(new TermQuery(new Term(TOPIC, topic)), BooleanClause.Occur.FILTER);
        }
        var stored = searcher.storedFields();
        var matches = new ArrayList<String>();
        for (var hit : searcher.search(query.build(), limit, ORDER).scoreDocs) {
            matches.add(stored.document(hit.doc).get(KEY));
        }
        return List.copyOf(matches);
    }

    /** 停止实例时释放固定索引及分词器。 */
    @Override
    public void close() throws IOException {
        try (analyzer; directory; reader) {
            // 按阅读器、索引、分词器的逆序关闭依赖。
        }
    }
}
