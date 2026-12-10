package bizatlas.v2.search;

import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/** 外部向量只在独立部署开关打开且批准文件与额度目录可用时参与短列表。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "bizatlas.search.semantic", name = "enabled", havingValue = "true")
class SemanticSearchConfiguration {
    @Bean
    SemanticKnowledgeSearch semanticKnowledgeSearch(
            ObjectMapper json, MeterRegistry metrics,
            @Value("${bizatlas.search.elasticsearch.origin}") URI elastic,
            @Value("${bizatlas.search.semantic.namespace}") String namespace,
            @Value("${bizatlas.search.semantic.read-api-key}") String readApiKey,
            @Value("${bizatlas.search.semantic.origin}") URI origin,
            @Value("${bizatlas.search.semantic.model}") String model,
            @Value("${bizatlas.search.semantic.revision}") String revision,
            @Value("${bizatlas.search.semantic.dimensions}") int dimensions,
            @Value("${bizatlas.search.semantic.chunking}") String chunking,
            @Value("${bizatlas.search.semantic.approval}") Path approval,
            @Value("${bizatlas.search.semantic.ledger}") Path ledger,
            @Value("${bizatlas.search.semantic.api-key}") String apiKey) {
        var profile = new SemanticEmbeddingProfile(origin, model, revision, dimensions, chunking);
        var grant = new EmbeddingGrant(approval, ledger, Clock.systemUTC(), json);
        var embedding = new OpenAiSearchEmbedding(json, profile, grant, metrics, apiKey);
        return new SemanticKnowledgeSearch(json, elastic, namespace, readApiKey, embedding);
    }
}
