package bizatlas.v2.search;

import java.net.URI;
import java.util.List;

import bizatlas.v2.contracts.GovernanceAccessToken;
import bizatlas.v2.contracts.GovernanceWorker;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/** 将已登记的搜索发布与撤回组接入正常运行的搜索实例，分别确认，不因另一组延迟而阻塞。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "bizatlas.governance.projection.continuous", havingValue = "true")
class SearchGovernanceRuntime {
    @Bean
    GovernanceAccessToken governanceToken(ObjectMapper json, @Value("${BIZATLAS_V2_ISSUER}") URI issuer,
            @Value("${BIZATLAS_V2_GOVERNANCE_CLIENT_ID}") String clientId,
            @Value("${BIZATLAS_V2_GOVERNANCE_CLIENT_SECRET}") String secret) {
        return new GovernanceAccessToken(json, issuer, clientId, secret, List.of("knowledge.projection.read"));
    }

    @Bean
    PublicationProjection governanceProjection(ObjectMapper json, GovernanceAccessToken token) {
        return new PublicationProjection(json, token::bearer);
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    GovernanceWorker searchPublicationWorker(PublicationProjection projection, MeterRegistry metrics) {
        return worker(projection, metrics, PublicationProjection.Operation.PUBLISH, "search-publication");
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    GovernanceWorker searchWithdrawalWorker(PublicationProjection projection, MeterRegistry metrics) {
        return worker(projection, metrics, PublicationProjection.Operation.WITHDRAW, "search-withdrawal");
    }

    private GovernanceWorker worker(PublicationProjection projection, MeterRegistry metrics,
                                    PublicationProjection.Operation operation, String role) {
        var failures = metrics.counter("bizatlas.governance.worker.failures", "role", role);
        var acknowledged = metrics.counter("bizatlas.governance.projection.confirmed", "role", role);
        return new GovernanceWorker(role, failures::increment, running ->
                projection.follow(operation, running, batch -> acknowledged.increment(batch.acknowledged())));
    }
}
