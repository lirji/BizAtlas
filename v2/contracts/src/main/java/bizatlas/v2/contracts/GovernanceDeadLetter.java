package bizatlas.v2.contracts;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

import bizatlas.contract.error.ValidationException;
import org.apache.rocketmq.common.message.MessageExt;
import tools.jackson.core.JacksonException;

/** 确定性坏消息只保留物理定位和正文摘要，正文留在受控 Broker。 */
public record GovernanceDeadLetter(String failureId, String group, String topic, String broker, int queueId,
                                   long queueOffset, String expectedType, String eventKey, String payloadSha256,
                                   String reason) {
    /** 解码和业务分离。只有解码拒绝可以隔离，权威、事务或网络失败沿原位点重试。 */
    public static <T> GovernanceBatchConsumer.Handler isolate(String group, EventSchema schema, Decoder<T> decoder,
            BusinessHandler<T> handler, Store store) {
        return raw -> {
            T event;
            try {
                event = decoder.decode(raw);
            } catch (JacksonException | ValidationException rejected) {
                if (store == null) {
                    throw rejected;
                }
                var reason = rejected instanceof ValidationException invalid ? invalid.error().code()
                        : MessageErrorCode.EVENT_JSON_INVALID.code();
                store.save(from(group, schema, raw, reason));
                return;
            }
            handler.apply(event);
        };
    }

    private static GovernanceDeadLetter from(String group, EventSchema schema, MessageExt raw, String reason) {
        var location = String.join("\n", group, raw.getTopic(), raw.getBrokerName(),
                Integer.toString(raw.getQueueId()), Long.toString(raw.getQueueOffset()));
        var key = raw.getKeys();
        return new GovernanceDeadLetter(sha256(location.getBytes(StandardCharsets.UTF_8)), group, raw.getTopic(),
                raw.getBrokerName(), raw.getQueueId(), raw.getQueueOffset(), schema.type(),
                uuid(key) ? key : "", sha256(raw.getBody() == null ? new byte[0] : raw.getBody()), reason);
    }

    /** 只保留可定位权威 Outbox 的规范 UUID，其他外部键无需记录原文。 */
    public static boolean uuid(String key) {
        if (key == null || key.length() != 36) {
            return false;
        }
        try {
            return UUID.fromString(key).toString().equals(key);
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    private static String sha256(byte[] body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException(missing);
        }
    }

    @FunctionalInterface public interface Decoder<T> { T decode(MessageExt raw); }
    @FunctionalInterface public interface BusinessHandler<T> { void apply(T event) throws Exception; }
    @FunctionalInterface public interface Store { void save(GovernanceDeadLetter failure) throws Exception; }
}
