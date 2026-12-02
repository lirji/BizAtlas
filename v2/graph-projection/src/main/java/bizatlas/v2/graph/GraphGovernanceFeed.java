package bizatlas.v2.graph;

import java.util.UUID;

import org.apache.rocketmq.client.consumer.DefaultLitePullConsumer;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.MessageExt;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 发布与撤回各自使用消费位点，只有按权威收敛或确认幂等后才提交。 */
final class GraphGovernanceFeed {
    private static final String TOPIC = "bizatlas_v2_knowledge_governance";
    private static final long FIRST_ONLINE_SEQUENCE = 1_000_000_000L;
    private static final long MAX_RELEASE = 0xffff_ffffL;
    private final ObjectMapper json;
    private final String namespace;

    GraphGovernanceFeed(ObjectMapper json, String namespace) {
        this.json = json;
        this.namespace = namespace;
    }

    /** 空批次安全提交，异常批次保留原位点等待重试。 */
    int consume(Operation operation, Handler handler) throws Exception {
        String nameserver = System.getenv("BIZATLAS_V2_ROCKETMQ_NAMESERVER");
        String topic = System.getenv().getOrDefault("BIZATLAS_V2_GOVERNANCE_TOPIC", TOPIC);
        if (nameserver == null || !nameserver.matches("127\\.0\\.0\\.1:[0-9]{1,5}") || !topic.matches(TOPIC + "(_[a-z0-9]{1,20})?")) {
            throw new IllegalArgumentException("图谱变更演练只使用隔离回环消息服务");
        }
        var consumer = new DefaultLitePullConsumer(operation.group + namespace.replace('-', '_'));
        consumer.setNamesrvAddr(nameserver);
        consumer.setVipChannelEnabled(false);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.setAutoCommit(false);
        consumer.setPullBatchSize(4);
        consumer.subscribe(topic, operation.event);
        try {
            consumer.start();
            var batch = consumer.poll(5000);
            for (var message : batch) {
                handler.apply(decode(message, operation));
            }
            consumer.commitSync();
            return batch.size();
        } finally {
            consumer.shutdown();
        }
    }

    private Event decode(MessageExt message, Operation operation) {
        if (!operation.event.equals(message.getTags()) || message.getBody() == null || message.getBody().length > 4096) {
            throw new IllegalArgumentException("图谱治理消息编码无效");
        }
        var body = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(message.getBody());
        if (body == null || !body.isObject() || body.size() != 7 || !positiveInteger(body, "version")
                || !positiveInteger(body, "originSequence") || !positiveInteger(body, "policyEpoch")) {
            throw new IllegalArgumentException("图谱治理消息字段无效");
        }
        var event = json.treeToValue(body, Event.class);
        if (!operation.event.equals(event.type()) || !"reference".equals(event.workspace())
                || event.eventId() == null || !event.eventId().equals(message.getKeys())
                || !UUID.fromString(event.eventId()).toString().equals(event.eventId())
                || event.originSequence() > MAX_RELEASE || operation == Operation.PUBLISHED && event.originSequence() < FIRST_ONLINE_SEQUENCE
                || !ReleaseTopology.precise(event.reference())) {
            throw new IllegalArgumentException("图谱治理消息不符合精确版本契约");
        }
        return event;
    }

    private static boolean positiveInteger(JsonNode body, String field) {
        var value = body.path(field);
        return value.isIntegralNumber() && value.canConvertToLong() && value.asLong() > 0;
    }

    interface Handler {
        void apply(Event event) throws Exception;
    }

    enum Operation {
        PUBLISHED("KnowledgeVersionPublished.v1", "bizatlas_v2_graph_release_"),
        WITHDRAWN("KnowledgeVersionWithdrawn.v1", "bizatlas_v2_graph_governance_");

        private final String event;
        private final String group;

        Operation(String event, String group) {
            this.event = event;
            this.group = group;
        }
    }

    record Event(String eventId, String type, String workspace, String knowledgeId, long version,
                 long originSequence, long policyEpoch) {
        String reference() { return knowledgeId + "@" + version; }
    }
}
