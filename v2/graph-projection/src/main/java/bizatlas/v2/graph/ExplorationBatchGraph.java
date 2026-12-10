package bizatlas.v2.graph;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.v2.contracts.ExplorationBatchEvent;
import bizatlas.v2.contracts.ExplorationBatchProjection;
import bizatlas.v2.contracts.GovernanceAccessToken;
import bizatlas.v2.contracts.GovernanceChannel;
import bizatlas.v2.contracts.GovernanceWorker;
import io.micrometer.core.instrument.MeterRegistry;
import org.neo4j.driver.Driver;
import org.neo4j.driver.SessionConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/** 通过既有 Neo4j 拓扑安装事务消费批次。普通查询仍要求精确权威许可。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = ExplorationBatchProjection.ENABLED, havingValue = "true")
class ExplorationBatchGraph {
    @Bean(initMethod = "start", destroyMethod = "close")
    GovernanceWorker graphBatchWorker(Driver driver, ObjectMapper json, GovernanceAccessToken token, MeterRegistry metrics,
            @Value("${BIZATLAS_V2_AUTHORITY_ORIGIN}") URI origin,
            @Value("${" + GovernanceChannel.NAMESERVER_ENV + "}") String nameserver,
            @Value("${" + GovernanceChannel.TOPIC_ENV + ":" + GovernanceChannel.TOPIC + "}") String topic) {
        var namespace = GraphWithdrawal.namespace();
        var projection = new ExplorationBatchProjection(json, origin, token::bearer, ExplorationBatchProjection.Kind.GRAPH);
        var failures = metrics.counter("bizatlas.governance.worker.failures", "role", "graph-exploration-batch");
        var confirmed = metrics.counter("bizatlas.governance.projection.confirmed", "role", "graph-exploration-batch");
        return projection.worker(nameserver, topic, failures::increment, (event, input) -> {
            try (var session = driver.session(SessionConfig.forDatabase("neo4j"))) {
                if (event.withdrawn()) {
                    ReleaseTopology.withdrawBatch(session, namespace, event.candidateRelease(), event.policyEpoch());
                    return;
                }
                var candidate = read(event, input, json);
                ReleaseTopology.installBatch(session, namespace, candidate);
                ReleaseTopology.verifyBatch(session, namespace, candidate);
            }
        }, batch -> confirmed.increment(batch.acknowledged()));
    }

    /** 拓扑端点只保存精确标识。内容、关系条件及标题仍取当次权威确认。 */
    private static ReleaseTopology.Publication read(ExplorationBatchEvent event, ExplorationBatchProjection.Input input,
                                                       ObjectMapper json) throws InfrastructureException {
        var nodes = new LinkedHashSet<String>();
        var seen = new HashSet<String>();
        var edges = new ArrayList<Map<String, String>>(input.rows().size());
        for (var row : input.rows()) {
            String ref = row.path("ref").asString("");
            String source = row.path("source").asString("");
            String target = row.path("target").asString("");
            if (!row.isObject() || row.size() != 3 || !ReleaseTopology.precise(ref)
                    || !ReleaseTopology.precise(source) || !ReleaseTopology.precise(target)
                    || source.equals(target) || !seen.add(ref)) {
                throw new InfrastructureException(GraphErrorCode.TOPOLOGY_REFERENCE_INVALID);
            }
            nodes.add(source);
            nodes.add(target);
            edges.add(Map.of("ref", ref, "source", source, "target", target));
        }
        return new ReleaseTopology.Publication(event.candidateRelease(), event.policyEpoch(), ReleaseTopology.digest(edges, json),
                List.copyOf(nodes), List.copyOf(edges));
    }
}
