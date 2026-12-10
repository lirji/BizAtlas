package bizatlas.v2.catalog;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.contracts.ExplorationBatchProjection;
import bizatlas.v2.contracts.GovernanceAccessToken;
import bizatlas.v2.contracts.GovernanceChannel;
import bizatlas.v2.contracts.GovernanceWorker;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 在同一受控目录模型中装载原生发行。历史快照与缓存仍以精确发行键隔离。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = ExplorationBatchProjection.ENABLED, havingValue = "true")
class ExplorationBatchCatalog {
    private static final int MAX_MODULES = 2_500;

    @Bean
    GovernanceAccessToken catalogBatchToken(ObjectMapper json, @Value("${BIZATLAS_V2_ISSUER}") URI issuer,
            @Value("${BIZATLAS_V2_GOVERNANCE_CLIENT_ID}") String clientId,
            @Value("${BIZATLAS_V2_GOVERNANCE_CLIENT_SECRET}") String secret) {
        return new GovernanceAccessToken(json, issuer, clientId, secret, List.of(ExplorationBatchProjection.SCOPE));
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    GovernanceWorker catalogBatchWorker(ReleaseCatalog catalog, ObjectMapper json, GovernanceAccessToken token, MeterRegistry metrics,
            @Value("${BIZATLAS_V2_AUTHORITY_ORIGIN}") URI origin,
            @Value("${BIZATLAS_V2_DIRECTORY_AUTHORITY_ORIGIN}") URI readerAuthority,
            @Value("${" + GovernanceChannel.NAMESERVER_ENV + "}") String nameserver,
            @Value("${" + GovernanceChannel.TOPIC_ENV + ":" + GovernanceChannel.TOPIC + "}") String topic) {
        if (!origin.resolve("/").equals(readerAuthority.resolve("/"))) {
            throw new ValidationException(CacheErrorCode.BATCH_AUTHORITY_MISMATCH);
        }
        var projection = new ExplorationBatchProjection(json, origin, token::bearer, ExplorationBatchProjection.Kind.CATALOG);
        var failures = metrics.counter("bizatlas.governance.worker.failures", "role", "catalog-exploration-batch");
        var confirmed = metrics.counter("bizatlas.governance.projection.confirmed", "role", "catalog-exploration-batch");
        return projection.worker(nameserver, topic, failures::increment, (event, input) -> {
            var snapshot = snapshot(Math.toIntExact(event.candidateRelease()), input);
            if (event.withdrawn()) {
                catalog.retire(snapshot);
                catalog.clearCache(snapshot);
            } else {
                catalog.install(snapshot);
                catalog.verify(snapshot);
            }
        }, batch -> confirmed.increment(batch.acknowledged()));
    }

    /** 沿目录导出的现有字段优先级取固定候选的模块职责。 */
    static CatalogSnapshot snapshot(int sequence, ExplorationBatchProjection.Input input) throws InfrastructureException {
        if (input.rows().size() != 1 || !input.rows().get(0).path("topics").isObject()) throw incomplete();
        var modules = new ArrayList<CatalogSnapshot.Module>();
        for (var entry : input.rows().get(0).path("topics").properties()) {
            var groups = entry.getValue().path("moduleGroups");
            if (!groups.isMissingNode() && !groups.isArray()) throw incomplete();
            for (var group : groups) {
                var rows = group.path("modules");
                if (!rows.isArray() || rows.size() + modules.size() > MAX_MODULES) throw incomplete();
                for (var module : rows) {
                    var summary = text(module.path("definition"), text(module.path("description"),
                            entry.getValue().path("scope").asString("")));
                    modules.add(new CatalogSnapshot.Module(entry.getKey(), module.path("key").asString(""),
                            module.path("title").asString(""), summary));
                }
            }
        }
        return new CatalogSnapshot(sequence, input.sha256(), modules);
    }

    private static String text(JsonNode value, String fallback) {
        var text = value.asString("");
        return text.isBlank() ? fallback : text;
    }

    private static InfrastructureException incomplete() {
        return new InfrastructureException(CacheErrorCode.BATCH_INSTALL_INCOMPLETE);
    }
}
