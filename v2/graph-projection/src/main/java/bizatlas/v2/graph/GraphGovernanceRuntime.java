package bizatlas.v2.graph;

import java.net.URI;
import java.util.List;
import java.util.function.Consumer;

import bizatlas.v2.contracts.GovernanceAccessToken;
import bizatlas.v2.contracts.GovernanceBatchConsumer;
import bizatlas.v2.contracts.GovernanceWorker;
import io.micrometer.core.instrument.MeterRegistry;
import org.neo4j.driver.Driver;
import org.neo4j.driver.SessionConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/** 图谱常驻监听同一主题的两个历史组。复用驱动，分别维护发布拓扑与撤回墓碑。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "bizatlas.governance.projection.continuous", havingValue = "true")
class GraphGovernanceRuntime {
    private final String namespace = GraphWithdrawal.namespace();

    @Bean
    GovernanceAccessToken governanceToken(ObjectMapper json, @Value("${BIZATLAS_V2_ISSUER}") URI issuer,
            @Value("${BIZATLAS_V2_GOVERNANCE_CLIENT_ID}") String clientId,
            @Value("${BIZATLAS_V2_GOVERNANCE_CLIENT_SECRET}") String secret) {
        return new GovernanceAccessToken(json, issuer, clientId, secret,
                List.of("knowledge.projection.read", "knowledge.membership.read", "knowledge.graph.rebuild"));
    }

    @Bean
    GraphGovernanceFeed governanceFeed(ObjectMapper json) {
        return new GraphGovernanceFeed(json, namespace);
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    GovernanceWorker graphPublicationWorker(Driver driver, ProjectionAccess authority, GraphGovernanceFeed feed,
                                            GovernanceAccessToken token, ObjectMapper json, MeterRegistry metrics) {
        var role = "graph-publication";
        var confirmed = confirmed(metrics, role);
        return new GovernanceWorker(role, failures(metrics, role), running -> {
            try (var session = driver.session(SessionConfig.forDatabase("neo4j"))) {
                GraphGovernanceInbox.ensureConstraint(session);
                feed.follow(session, GraphGovernanceFeed.Operation.PUBLISHED, running,
                        event -> GraphProjection.installPublication(session, namespace, event, authority, token.bearer(), json),
                        confirmed);
            }
        });
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    GovernanceWorker graphWithdrawalWorker(Driver driver, ProjectionAccess authority, GraphGovernanceFeed feed,
                                           GovernanceAccessToken token, ObjectMapper json, MeterRegistry metrics) {
        var role = "graph-withdrawal";
        var confirmed = confirmed(metrics, role);
        var withdrawal = new GraphWithdrawal(json, namespace);
        return new GovernanceWorker(role, failures(metrics, role), running -> {
            try (var session = driver.session(SessionConfig.forDatabase("neo4j"))) {
                feed.follow(session, GraphGovernanceFeed.Operation.WITHDRAWN, running,
                        withdrawal.handler(session, authority, token::bearer), confirmed);
            }
        });
    }

    private static Consumer<GovernanceBatchConsumer.BatchReceipt> confirmed(MeterRegistry metrics, String role) {
        var acknowledged = metrics.counter("bizatlas.governance.projection.confirmed", "role", role);
        return batch -> acknowledged.increment(batch.acknowledged());
    }

    private static Runnable failures(MeterRegistry metrics, String role) {
        return metrics.counter("bizatlas.governance.worker.failures", "role", role)::increment;
    }
}
