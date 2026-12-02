package bizatlas.v2.reconciliation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;

import org.apache.rocketmq.common.message.MessageExt;

/** 确定性消费错误保存定位和正文摘要，异常正文留在消息服务的原位点。 */
record DeadLetter(String failureKey, String topic, int queueId, long queueOffset, String bodySha256,
                  String failureCode, LocalDateTime failedAt) {
    static final String MALFORMED = "MALFORMED_EVENT";
    static final String MISMATCH = "REQUEST_MISMATCH";

    /** 跨消费重试保存同一物理消息的一条处置回执。 */
    static DeadLetter from(MessageExt event, String code) {
        var location = event.getTopic() + "\n" + event.getStoreHost() + "\n" + event.getCommitLogOffset()
                + "\n" + event.getQueueId() + "\n" + event.getQueueOffset();
        byte[] body = event.getBody();
        return new DeadLetter(sha(location.getBytes(StandardCharsets.UTF_8)), event.getTopic(), event.getQueueId(),
                event.getQueueOffset(), sha(body == null ? new byte[0] : body), code, null);
    }

    private static String sha(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("运行环境未提供 SHA-256", missing);
        }
    }
}
