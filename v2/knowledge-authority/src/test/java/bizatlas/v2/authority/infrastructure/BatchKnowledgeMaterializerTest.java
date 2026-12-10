package bizatlas.v2.authority.infrastructure;

import static bizatlas.v2.authority.domain.PublicationErrorCode.CONFLICT;
import static bizatlas.v2.authority.domain.PublicationErrorCode.INVALID_CONTENT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;

import bizatlas.contract.error.BusinessException;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 用隔离 MySQL 和仓库原生批次校验真实 Mapper、精确复用及失败回滚。 */
@EnabledIfEnvironmentVariable(named = "BIZATLAS_BATCH_MATERIALIZER_JDBC",
        matches = "jdbc:mysql://127\\.0\\.0\\.1:[0-9]{1,5}/bizatlas_v2_governance_sandbox_product_materializer")
class BatchKnowledgeMaterializerTest {
    @Test
    void preservesWireIdentityEvidenceAndInheritedFacetLabels() throws Exception {
        var dataSource = new UnpooledDataSource("com.mysql.cj.jdbc.Driver",
                System.getenv("BIZATLAS_BATCH_MATERIALIZER_JDBC"), "batch_materializer",
                System.getenv("BIZATLAS_BATCH_MATERIALIZER_DATABASE_PASSWORD"));
        var config = new Configuration(new Environment("batch-materializer", new JdbcTransactionFactory(), dataSource));
        config.setMapUnderscoreToCamelCase(true);
        try (var mappings = getClass().getResourceAsStream("/mapper/BatchKnowledgeMapper.xml")) {
            new XMLMapperBuilder(mappings, config, "mapper/BatchKnowledgeMapper.xml", config.getSqlFragments()).parse();
        }
        var json = new ObjectMapper();
        var manifest = json.readTree(Files.readAllBytes(Path.of(System.getenv("BIZATLAS_BATCH_MATERIALIZER_MANIFEST"))));
        var sessions = new SqlSessionFactoryBuilder().build(config);
        try (var session = sessions.openSession()) {
            var materializer = new BatchKnowledgeMaterializer(session.getMapper(BatchKnowledgeMapper.class), json);
            int sourcesBefore = count(session, "SELECT COUNT(*) FROM source_record");
            var first = materializer.materialize(1, 1, 1, manifest);
            assertEquals(manifest.path("cards").size(), first.cards().size());
            assertEquals(first, materializer.materialize(1, 1, 1, manifest));
            assertEquals(first.cards().size(), count(session, "SELECT COUNT(*) FROM knowledge_version"));
            assertEquals(first.cards().size(), count(session, "SELECT COUNT(*) FROM search_document"));
            assertEquals(sourcesBefore + manifest.path("sources").size(), count(session, "SELECT COUNT(*) FROM source_record"));
            assertTrue(count(session, "SELECT COUNT(*) FROM knowledge_claim WHERE declared_level='E1'") > 0);
            assertTrue(count(session, "SELECT COUNT(*) FROM evidence_link") > 0);
            assertEquals(2, count(session, "SELECT COUNT(*) FROM taxonomy_term WHERE term_code='terminal.ops' AND label='运营端'"));
            rejectCardReplacement(materializer, manifest);
            rejectE2(materializer, manifest);
            session.rollback();
        }
        try (var verification = sessions.openSession()) {
            assertEquals(0, count(verification, "SELECT COUNT(*) FROM knowledge_version"));
            assertEquals(0, count(verification, "SELECT COUNT(*) FROM evidence_link"));
            assertEquals(1, count(verification, "SELECT COUNT(*) FROM taxonomy_version"));
        }
    }

    private static void rejectCardReplacement(BatchKnowledgeMaterializer materializer, JsonNode manifest) {
        var altered = manifest.deepCopy();
        ((ObjectNode) altered.path("cards").get(0).path("card")).put("summary", "与已登记摘要冲突");
        var error = assertThrows(BusinessException.class, () -> materializer.materialize(1, 1, 1, altered));
        assertEquals(CONFLICT, error.error());
    }

    private static void rejectE2(BatchKnowledgeMaterializer materializer, JsonNode manifest) {
        var altered = manifest.deepCopy();
        ((ObjectNode) altered.path("cards").get(0).path("card").path("claims").get(0)).put("level", "E2");
        var error = assertThrows(BusinessException.class, () -> materializer.materialize(1, 1, 1, altered));
        assertEquals(INVALID_CONTENT, error.error());
    }

    private static int count(SqlSession session, String query) throws SQLException {
        try (var statement = session.getConnection().createStatement(); var results = statement.executeQuery(query)) {
            results.next();
            return results.getInt(1);
        }
    }
}
