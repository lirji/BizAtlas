package bizatlas.v2.contracts;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import bizatlas.contract.error.SystemException;
import bizatlas.contract.error.ValidationException;
import org.apache.rocketmq.common.message.MessageExt;
import tools.jackson.databind.ObjectMapper;

/** 批次事件只携带冻结标识和策略水位，消费者用自己的服务身份回读实际投影输入。 */
public record ExplorationBatchEvent(String eventId, String type, String workspace, long batchId, long baseRelease,
                                    long candidateRelease, String sha256, long policyEpoch) {
    /** 消费前固定消息 Tag、Key 与正文，并拒绝未登记的治理事件类型。 */
    public static ExplorationBatchEvent decode(ObjectMapper json, MessageExt raw) {
        var schema = EventSchema.governance(raw.getTags());
        if (schema != EventSchema.BATCH_PREPARED && schema != EventSchema.BATCH_PUBLISHED
                && schema != EventSchema.BATCH_WITHDRAWN) {
            throw new ValidationException(MessageErrorCode.BATCH_IDENTITY_MISMATCH);
        }
        var event = json.treeToValue(schema.read(json, raw.getBody()), ExplorationBatchEvent.class);
        if (!event.eventId.equals(raw.getKeys()) || event.candidateRelease <= event.baseRelease) {
            throw new ValidationException(MessageErrorCode.BATCH_IDENTITY_MISMATCH);
        }
        return event;
    }

    /** 权威在输入响应中签回持久化事件字段的固定摘要，消费者先核对再执行本地副作用。 */
    public String identitySha256() {
        var identity = String.join("\n", eventId, type, workspace, Long.toString(batchId), Long.toString(baseRelease),
                Long.toString(candidateRelease), sha256, Long.toString(policyEpoch));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new SystemException(MessageErrorCode.BATCH_IDENTITY_DIGEST_UNAVAILABLE,
                    MessageErrorCode.BATCH_IDENTITY_DIGEST_UNAVAILABLE.message(), unavailable);
        }
    }

    /** 撤回消费只能执行隔离或清理，迟到的装配事件由权威以 410 结束。 */
    public boolean withdrawn() {
        return EventSchema.BATCH_WITHDRAWN.type().equals(type);
    }
}
