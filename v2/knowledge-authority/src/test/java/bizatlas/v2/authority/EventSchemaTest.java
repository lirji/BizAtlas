package bizatlas.v2.authority;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.UUID;

import org.apache.rocketmq.common.message.MessageExt;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import bizatlas.v2.contracts.EventSchema;
import bizatlas.v2.contracts.GovernanceDeadLetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 保护已落库事件的线格式，以及会阻断消费或改变精确引用的坏消息。 */
class EventSchemaTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void acceptsOnlinePublicationAndHistoricalWithdrawal() {
        var published = governance(EventSchema.PUBLISHED, 1_000_000_000);
        assertEquals(published, EventSchema.PUBLISHED.read(json, json.writeValueAsBytes(published)));
        var withdrawn = governance(EventSchema.WITHDRAWN, 81);
        assertEquals(withdrawn, EventSchema.WITHDRAWN.read(json, json.writeValueAsBytes(withdrawn)));
    }

    @Test
    void rejectsWrongOperationAndOutOfRangeReferences() {
        var body = governance(EventSchema.WITHDRAWN, 81);
        assertThrows(IllegalArgumentException.class, () -> EventSchema.PUBLISHED.read(json, json.writeValueAsBytes(body)));
        body.put("version", 4_294_967_296L);
        assertThrows(IllegalArgumentException.class, () -> EventSchema.WITHDRAWN.read(json, json.writeValueAsBytes(body)));
        body.put("version", 1);
        body.put("knowledgeId", "check.plm.change\n");
        assertThrows(IllegalArgumentException.class, () -> EventSchema.WITHDRAWN.read(json, json.writeValueAsBytes(body)));
    }

    @Test
    void refusesDuplicateKeysAndTrailingDataBeforeMapping() {
        var body = governance(EventSchema.PUBLISHED, 1_000_000_000);
        String payload = body.toString();
        String duplicate = "{\"version\":2," + payload.substring(1);
        assertThrows(JacksonException.class, () -> EventSchema.PUBLISHED.read(json, duplicate.getBytes(StandardCharsets.UTF_8)));
        assertThrows(JacksonException.class, () -> EventSchema.PUBLISHED.read(json, (payload + "{}").getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void preservesTheExistingReconciliationPayloadAndIntegerEncoding() {
        var body = json.createObjectNode()
                .put("requestId", UUID.randomUUID().toString())
                .put("releaseNo", 81)
                .put("sourceSha256", "a".repeat(64))
                .put("expectedModules", 175);
        assertEquals(body, EventSchema.RECONCILIATION.read(json, json.writeValueAsBytes(body)));
        body.put("expectedModules", 175.0);
        assertThrows(IllegalArgumentException.class, () -> EventSchema.RECONCILIATION.read(json, json.writeValueAsBytes(body)));
        body.put("expectedModules", 175);
        body.put("type", EventSchema.RECONCILIATION.type());
        assertThrows(IllegalArgumentException.class, () -> EventSchema.RECONCILIATION.read(json, json.writeValueAsBytes(body)));
    }

    @Test
    void isolatesMalformedPayloadOnlyAfterDurableDisposition() throws Exception {
        var raw = new MessageExt();
        raw.setTopic("test");
        raw.setBrokerName("broker");
        raw.setQueueId(2);
        raw.setQueueOffset(17);
        raw.setKeys("外部键原文不入审计");
        raw.setBody("{".getBytes(StandardCharsets.UTF_8));
        var saved = new ArrayList<GovernanceDeadLetter>();
        var type = EventSchema.WITHDRAWN;
        var handler = GovernanceDeadLetter.isolate("fixture", type, message -> type.read(json, message.getBody()),
                event -> { throw new AssertionError(); }, saved::add);
        handler.apply(raw);
        handler.apply(raw);
        assertEquals(2, saved.size());
        assertEquals(saved.getFirst(), saved.getLast());
        assertEquals("", saved.getFirst().eventKey());
        assertEquals("MESSAGE_EVENT_JSON_INVALID", saved.getFirst().reason());
        assertEquals(64, saved.getFirst().payloadSha256().length());
        var unavailable = GovernanceDeadLetter.isolate("fixture", type, message -> type.read(json, message.getBody()),
                event -> { throw new AssertionError(); }, failure -> { throw new IOException(); });
        assertThrows(IOException.class, () -> unavailable.apply(raw));
    }

    @Test
    void downstreamFailureMustStillBlockTheOffset() {
        var type = EventSchema.WITHDRAWN;
        var raw = new MessageExt();
        raw.setBody(json.writeValueAsBytes(governance(type, 81)));
        var saved = new ArrayList<GovernanceDeadLetter>();
        var handler = GovernanceDeadLetter.isolate("fixture", type, message -> type.read(json, message.getBody()),
                event -> { throw new IOException(); }, saved::add);
        assertThrows(IOException.class, () -> handler.apply(raw));
        assertTrue(saved.isEmpty());
    }

    private ObjectNode governance(EventSchema schema, int sequence) {
        return json.createObjectNode()
                .put("eventId", UUID.randomUUID().toString())
                .put("type", schema.type())
                .put("workspace", "reference")
                .put("knowledgeId", "check.plm.change")
                .put("version", 1)
                .put("originSequence", sequence)
                .put("policyEpoch", Long.MAX_VALUE);
    }
}
