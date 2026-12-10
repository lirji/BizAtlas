package bizatlas.v2.authority.application;

import java.util.List;
import java.util.Map;

import bizatlas.v2.contracts.ExplorationBatchEvent;
import tools.jackson.databind.JsonNode;

/** 权威批次用例在同一个持锁事务内登记投影输入、读取预装确认或提交后续事件。 */
public interface BatchDeliveryStore {
    /** 返回当前预装事件和四个投影组件是否都已确认。 */
    Prepared prepared(long batchId);

    /** 保存当前数据库验证出来的冻结输入并登记预装出箱。 */
    void prepare(ExplorationBatchEvent event, Map<String, JsonNode> inputs);

    /** 原子发行时复算输入，确保预装结果对应实际写入。 */
    boolean matches(long batchId, Map<String, JsonNode> inputs);

    /** 发行或撤回决定与批次出箱共用一笔数据库事务。 */
    void enqueue(ExplorationBatchEvent event);

    /** 返回已耗尽自动投递周期的未确认事件。 */
    ExplorationBatchEvent exhausted(long batchId, String eventId);

    /** 重新启用已审计的原事件，保留 UUID 和精确回执身份。 */
    void requeue(ExplorationBatchEvent event);

    /** 运营回读分别显示发送、预装、实际发行或撤回消费的确认。 */
    List<DeliveryProgress> progress(long batchId);

    record Prepared(String eventId, long policyEpoch, boolean ready) {}

    record DeliveryProgress(String type, String eventId, long policyEpoch, boolean brokerConfirmed, int attempts,
                            List<String> confirmedComponents) {}
}
