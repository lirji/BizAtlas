package bizatlas.v2.resources;

import java.net.URI;
import java.util.HashSet;
import java.util.List;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.v2.contracts.ExplorationBatchEvent;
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

/** 批次素材复用已登记原件，安装和回读均核对存储中的真实 PNG。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = ExplorationBatchProjection.ENABLED, havingValue = "true")
class ExplorationBatchMedia {
    @Bean
    GovernanceAccessToken mediaBatchToken(ObjectMapper json, @Value("${BIZATLAS_V2_ISSUER}") URI issuer,
            @Value("${BIZATLAS_V2_GOVERNANCE_CLIENT_ID}") String clientId,
            @Value("${BIZATLAS_V2_GOVERNANCE_CLIENT_SECRET}") String secret) {
        return new GovernanceAccessToken(json, issuer, clientId, secret, List.of(ExplorationBatchProjection.SCOPE));
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    GovernanceWorker mediaBatchWorker(StorageProvider storage, ObjectMapper json, GovernanceAccessToken token, MeterRegistry metrics,
            @Value("${BIZATLAS_V2_AUTHORITY_ORIGIN}") URI origin,
            @Value("${" + GovernanceChannel.NAMESERVER_ENV + "}") String nameserver,
            @Value("${" + GovernanceChannel.TOPIC_ENV + ":" + GovernanceChannel.TOPIC + "}") String topic) {
        var projection = new ExplorationBatchProjection(json, origin, token::bearer, ExplorationBatchProjection.Kind.MEDIA);
        var failures = metrics.counter("bizatlas.governance.worker.failures", "role", "media-exploration-batch");
        var confirmed = metrics.counter("bizatlas.governance.projection.confirmed", "role", "media-exploration-batch");
        return projection.worker(nameserver, topic, failures::increment, (event, input) -> verify(storage, event, input),
                batch -> confirmed.increment(batch.acknowledged()));
    }

    /** 撤回只移除此版权威绑定。同一内容地址可被 R81 及其他发行继续授权使用。 */
    private static void verify(StorageProvider storage, ExplorationBatchEvent event, ExplorationBatchProjection.Input input)
            throws Exception {
        if (event.withdrawn()) return;
        var associations = new HashSet<ReferenceAssets.Key>();
        var checkedObjects = new HashSet<String>();
        for (var row : input.rows()) {
            var sequence = row.path("sequence");
            var version = row.path("version");
            if (!sequence.isIntegralNumber() || !sequence.canConvertToInt() || sequence.asLong() != event.candidateRelease()
                    || !version.isIntegralNumber() || !version.canConvertToInt()) {
                throw new InfrastructureException(ResourceErrorCode.AUTHORITY_REFERENCE_MISMATCH);
            }
            var key = new ReferenceAssets.Key(sequence.asInt(), row.path("knowledgeId").asString(""),
                    version.asInt(), row.path("assetId").asString(""));
            if (!associations.add(key)) {
                throw new InfrastructureException(ResourceErrorCode.AUTHORITY_REFERENCE_MISMATCH);
            }
            String digest = row.path("sha256").asString("");
            ReferenceImage.pathKey(digest);
            if (checkedObjects.add(digest)) storage.read(digest);
        }
    }
}
