package bizatlas.v2.graph;

import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.apache.rocketmq.client.consumer.DefaultLitePullConsumer;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.MessageExt;
import org.neo4j.driver.Session;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 按精确版本给已撤回节点加失效标记，保留已入库投影和旧发行历史。 */
final class GraphWithdrawal {
    private static final String TOPIC = "bizatlas_v2_knowledge_governance";
    private static final String TYPE = "KnowledgeVersionWithdrawn.v1";
    private static final Pattern KNOWLEDGE_ID = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+");
    private final ObjectMapper json;
    private final String namespace;

    GraphWithdrawal(ObjectMapper json, String namespace) {
        this.json = json;
        this.namespace = namespace;
    }

    static String namespace() {
        String configured = System.getenv().getOrDefault("BIZATLAS_V2_GRAPH_PROJECTION_NAMESPACE", "reference");
        if (!configured.matches("[a-z][a-z0-9-]{0,31}")) {
            throw new IllegalArgumentException("图谱治理投影命名空间无效");
        }
        return configured;
    }

    /** Neo4j 提交回执及失效标记后才提交 MQ 消费位点。 */
    int consume(Session session) throws Exception {
        String nameserver = System.getenv("BIZATLAS_V2_ROCKETMQ_NAMESERVER");
        String topic = System.getenv().getOrDefault("BIZATLAS_V2_GOVERNANCE_TOPIC", TOPIC);
        if (nameserver == null || !nameserver.matches("127\\.0\\.0\\.1:[0-9]{1,5}") || !topic.matches(TOPIC + "(_[a-z0-9]{1,20})?")) {
            throw new IllegalArgumentException("图谱变更演练只使用隔离回环消息服务");
        }
        session.run("CREATE CONSTRAINT reference_withdrawal_key IF NOT EXISTS FOR (v:ReferenceWithdrawal) REQUIRE v.key IS UNIQUE").consume();
        session.run("CREATE CONSTRAINT reference_governance_inbox_key IF NOT EXISTS FOR (e:ReferenceGovernanceInbox) REQUIRE e.key IS UNIQUE").consume();
        var consumer = new DefaultLitePullConsumer("bizatlas_v2_graph_governance_" + namespace.replace('-', '_'));
        consumer.setNamesrvAddr(nameserver);
        consumer.setVipChannelEnabled(false);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.setAutoCommit(false);
        consumer.setPullBatchSize(4);
        consumer.subscribe(topic, TYPE);
        try {
            consumer.start();
            var batch = consumer.poll(5000);
            for (var message : batch) {
                apply(session, decode(message));
            }
            consumer.commitSync();
            return batch.size();
        } finally {
            consumer.shutdown();
        }
    }

    private Event decode(MessageExt message) {
        if (!TYPE.equals(message.getTags()) || message.getBody().length > 4096) {
            throw new IllegalArgumentException("图谱治理消息编码无效");
        }
        var body = json.readTree(message.getBody());
        if (!body.isObject() || body.size() != 7 || !positiveInteger(body, "version")
                || !positiveInteger(body, "originSequence") || !positiveInteger(body, "policyEpoch")) {
            throw new IllegalArgumentException("图谱治理消息字段无效");
        }
        var event = json.treeToValue(body, Event.class);
        if (!TYPE.equals(event.type()) || !"reference".equals(event.workspace())
                || event.eventId() == null || !event.eventId().equals(message.getKeys())
                || !UUID.fromString(event.eventId()).toString().equals(event.eventId())
                || event.knowledgeId() == null || event.knowledgeId().length() > 191
                || !KNOWLEDGE_ID.matcher(event.knowledgeId()).matches()) {
            throw new IllegalArgumentException("图谱治理消息不符合精确撤回契约");
        }
        return event;
    }

    private static boolean positiveInteger(JsonNode body, String field) {
        var value = body.path(field);
        return value.isIntegralNumber() && value.canConvertToLong() && value.asLong() > 0;
    }

    private void apply(Session session, Event event) {
        String body = json.writeValueAsString(event);
        Map<String, Object> parameters = Map.of("messageKey", namespace + ":" + event.eventId(), "body", body,
                "refKey", namespace + ":" + event.knowledgeId() + "@" + event.version(),
                "eventId", event.eventId(), "epoch", event.policyEpoch());
        session.executeWrite(tx -> {
            String previous = tx.run("""
                    MERGE (e:ReferenceGovernanceInbox {key: $messageKey})
                    ON CREATE SET e.body = $body
                    RETURN e.body AS body
                    """, parameters).single().get("body").asString();
            if (!body.equals(previous)) {
                throw new IllegalArgumentException("图谱收到同事件编号的不同撤回内容");
            }
            tx.run("""
                    MERGE (v:ReferenceWithdrawal {key: $refKey})
                    ON CREATE SET v.epoch = 0
                    FOREACH (unused IN CASE WHEN v.epoch < $epoch THEN [1] ELSE [] END |
                        SET v.epoch = $epoch, v.eventId = $eventId
                    )
                    """, parameters).consume();
            return null;
        });
    }

    record Event(String eventId, String type, String workspace, String knowledgeId, long version,
                 long originSequence, long policyEpoch) {}
}
