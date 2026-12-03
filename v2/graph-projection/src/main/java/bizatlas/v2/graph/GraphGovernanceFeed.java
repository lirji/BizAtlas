package bizatlas.v2.graph;

import bizatlas.contract.error.ValidationException;

import java.util.function.Consumer;
import org.apache.rocketmq.client.consumer.DefaultLitePullConsumer;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.MessageExt;
import tools.jackson.databind.ObjectMapper;

import bizatlas.v2.contracts.EventSchema;
import bizatlas.v2.contracts.GovernanceBatchConsumer;

/** 发布与撤回各自使用消费位点，只有按权威收敛或确认幂等后才提交。 */
final class GraphGovernanceFeed {
    private static final String TOPIC = "bizatlas_v2_knowledge_governance";
    private final ObjectMapper json;
    private final String namespace;

    GraphGovernanceFeed(ObjectMapper json, String namespace) {
        this.json = json;
        this.namespace = namespace;
    }

    /** 空批等待新消息，异常批次保留原位点等待重试。 */
    int consume(Operation operation, int polls, Handler handler,
                Consumer<GovernanceBatchConsumer.BatchReceipt> confirmed) throws Exception {
        String nameserver = System.getenv("BIZATLAS_V2_ROCKETMQ_NAMESERVER");
        String topic = System.getenv().getOrDefault("BIZATLAS_V2_GOVERNANCE_TOPIC", TOPIC);
        if (nameserver == null || !nameserver.matches("127\\.0\\.0\\.1:[0-9]{1,5}") || !topic.matches(TOPIC + "(_[a-z0-9]{1,20})?")) {
            throw new ValidationException(GraphErrorCode.MQ_CONFIGURATION_INVALID);
        }
        var consumer = new DefaultLitePullConsumer(operation.group + namespace.replace('-', '_'));
        consumer.setNamesrvAddr(nameserver);
        consumer.setVipChannelEnabled(false);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.setAutoCommit(false);
        consumer.setPullBatchSize(4);
        consumer.subscribe(topic, operation.schema.type());
        try {
            return GovernanceBatchConsumer.run(consumer, polls, message -> handler.apply(decode(message, operation)), confirmed);
        } finally {
            consumer.shutdown();
        }
    }

    private Event decode(MessageExt message, Operation operation) {
        var body = operation.schema.read(json, message.getBody());
        var event = json.treeToValue(body, Event.class);
        if (!operation.schema.type().equals(message.getTags()) || !event.eventId().equals(message.getKeys())) {
            throw new ValidationException(GraphErrorCode.MQ_IDENTITY_MISMATCH);
        }
        return event;
    }

    interface Handler {
        void apply(Event event) throws Exception;
    }

    enum Operation {
        PUBLISHED(EventSchema.PUBLISHED, "bizatlas_v2_graph_release_"),
        WITHDRAWN(EventSchema.WITHDRAWN, "bizatlas_v2_graph_governance_");

        private final EventSchema schema;
        private final String group;

        Operation(EventSchema schema, String group) {
            this.schema = schema;
            this.group = group;
        }
    }

    record Event(String eventId, String type, String workspace, String knowledgeId, long version,
                 long originSequence, long policyEpoch) {
        String reference() { return knowledgeId + "@" + version; }
    }
}
