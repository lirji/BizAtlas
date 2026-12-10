package bizatlas.v2.assistant.history;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class AssistantTurnDigestTest {
    @Test
    void defaultsKeepOldReplayAndTaskOrModelChangeMakesASeparateRequest() throws Exception {
        byte[] legacy = MessageDigest.getInstance("SHA-256").digest("81\ntrue\n订单退款？".getBytes(StandardCharsets.UTF_8));
        assertArrayEquals(legacy, AssistantTurnWrites.requestDigest(81, "订单退款？", true, "auto", "question"));
        assertFalse(MessageDigest.isEqual(legacy, AssistantTurnWrites.requestDigest(81, "订单退款？", true, "openai", "question")));
        assertFalse(MessageDigest.isEqual(legacy, AssistantTurnWrites.requestDigest(81, "订单退款？", true, "auto", "product-design")));
    }
}
