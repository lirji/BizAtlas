package bizatlas.v2.authority.application;

import java.util.Map;

import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.contracts.ExplorationBatchEvent;
import tools.jackson.databind.JsonNode;

/** 参考空间批次发行的权威写入边界，所有方法复用调用方的策略事务。 */
public interface BatchPublicationStore {
    Installed install(Administrator actor, long base, long candidate, JsonNode payload, String reason);

    void publish(Administrator actor, Installed installed);

    void withdraw(Administrator actor, long base, long candidate);

    Recorded previous(Administrator actor, String action, String key);

    boolean hasAudit(Administrator actor, long batchId, String action);

    void record(Administrator actor, String action, String key, byte[] requestSha,
                ExplorationBatchEvent event, String reason, String reviewMode, boolean personalPublicationConfirmed);

    /** 数据库清单标识留在事务中，投影输入只携带跨事务稳定的精确引用。 */
    record Installed(long baseManifestId, long candidateManifestId, Map<String, JsonNode> inputs) {}

    /** 幂等重放按原提交的参数摘要及事件回执返回。 */
    record Recorded(byte[] requestSha, String eventId, long policyEpoch) {}
}
