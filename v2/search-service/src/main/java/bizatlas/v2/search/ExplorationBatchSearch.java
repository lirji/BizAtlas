package bizatlas.v2.search;

import java.net.URI;

import bizatlas.v2.contracts.ExplorationBatchProjection;
import bizatlas.v2.contracts.GovernanceAccessToken;
import bizatlas.v2.contracts.GovernanceChannel;
import bizatlas.v2.contracts.GovernanceWorker;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/** 原生批次消费独立持久位点，继续复用现有搜索索引和正式写凭据。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = ExplorationBatchProjection.ENABLED, havingValue = "true")
class ExplorationBatchSearch {
    @Bean
    ExplorationBatchIndex explorationBatchIndex(ObjectMapper json,
            @Value("${BIZATLAS_V2_ELASTICSEARCH_ORIGIN}") URI elastic,
            @Value("${BIZATLAS_V2_SEARCH_PUBLICATION_INDEX}") String index,
            @Value("${BIZATLAS_V2_SEARCH_PROJECTION_API_KEY}") String apiKey) {
        return new ExplorationBatchIndex(json, elastic, index, apiKey);
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    GovernanceWorker searchBatchWorker(ExplorationBatchIndex index, ObjectMapper json, GovernanceAccessToken token, MeterRegistry metrics,
            @Value("${BIZATLAS_V2_AUTHORITY_ORIGIN}") URI authority,
            @Value("${" + GovernanceChannel.NAMESERVER_ENV + "}") String nameserver,
            @Value("${" + GovernanceChannel.TOPIC_ENV + ":" + GovernanceChannel.TOPIC + "}") String topic) {
        var projection = new ExplorationBatchProjection(json, authority, token::bearer, ExplorationBatchProjection.Kind.SEARCH);
        var failures = metrics.counter("bizatlas.governance.worker.failures", "role", "search-exploration-batch");
        var confirmed = metrics.counter("bizatlas.governance.projection.confirmed", "role", "search-exploration-batch");
        return projection.worker(nameserver, topic, failures::increment, index::apply,
                batch -> confirmed.increment(batch.acknowledged()));
    }
}
