package bizatlas.v2.graph;

import bizatlas.contract.error.ValidationException;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.neo4j.driver.Session;
import org.apache.rocketmq.common.message.MessageExt;
import tools.jackson.databind.ObjectMapper;

import bizatlas.v2.contracts.GovernanceBatchConsumer;
import bizatlas.v2.contracts.GovernanceChannel;
import bizatlas.v2.contracts.GovernanceDeadLetter;

/** 发布与撤回各自使用消费位点，只有按权威收敛或确认幂等后才提交。 */
final class GraphGovernanceFeed {
    private final ObjectMapper json;
    private final String namespace;
    private final String nameserver;
    private final String topic;

    GraphGovernanceFeed(ObjectMapper json, String namespace) {
        this.json = json;
        this.namespace = namespace;
        nameserver = System.getenv(GovernanceChannel.NAMESERVER_ENV);
        topic = System.getenv().getOrDefault(GovernanceChannel.TOPIC_ENV, GovernanceChannel.TOPIC);
        if (!GovernanceChannel.allowed(nameserver, topic)
                || GovernanceChannel.DAILY_NAMESPACE.equals(namespace) != GovernanceChannel.DAILY_TOPIC.equals(topic)) {
            throw new ValidationException(GraphErrorCode.MQ_CONFIGURATION_INVALID);
        }
    }

    /** 空批等待新消息，异常批次保留原位点等待重试。 */
    int consume(Session session, Operation operation, int polls, Handler handler,
                Consumer<GovernanceBatchConsumer.BatchReceipt> confirmed) throws Exception {
        return consume(session, operation, polls, null, handler, confirmed);
    }

    /** 常驻模式重用当前连接，持久化回执后才确认本组位置。 */
    void follow(Session session, Operation operation, BooleanSupplier running, Handler handler,
                Consumer<GovernanceBatchConsumer.BatchReceipt> confirmed) throws Exception {
        consume(session, operation, 0, running, handler, confirmed);
    }

    private int consume(Session session, Operation operation, int polls, BooleanSupplier running, Handler handler,
                        Consumer<GovernanceBatchConsumer.BatchReceipt> confirmed) throws Exception {
        var group = operation.channel.nameFor(namespace);
        var consumer = GovernanceBatchConsumer.consumer(group, nameserver);
        var schema = operation.channel.schema();
        consumer.subscribe(topic, schema.type());
        try {
            boolean continuous = running != null;
            var journal = continuous || GovernanceChannel.journalEnabled() ? new GraphGovernanceFailures(session, json) : null;
            var processing = GovernanceDeadLetter.isolate(group, schema, message -> decode(message, operation),
                    handler::apply, journal == null ? null : journal::save);
            if (continuous) {
                GovernanceBatchConsumer.follow(consumer, running, processing, confirmed);
                return 0;
            }
            return GovernanceBatchConsumer.run(consumer, polls, processing, confirmed);
        } finally {
            consumer.shutdown();
        }
    }

    private Event decode(MessageExt message, Operation operation) {
        var schema = operation.channel.schema();
        var body = schema.read(json, message.getBody());
        var event = json.treeToValue(body, Event.class);
        if (!schema.type().equals(message.getTags()) || !event.eventId().equals(message.getKeys())) {
            throw new ValidationException(GraphErrorCode.MQ_IDENTITY_MISMATCH);
        }
        return event;
    }

    interface Handler {
        void apply(Event event) throws Exception;
    }

    enum Operation {
        PUBLISHED(GovernanceChannel.ConsumerGroup.GRAPH_PUBLICATION),
        WITHDRAWN(GovernanceChannel.ConsumerGroup.GRAPH_WITHDRAWAL);

        private final GovernanceChannel.ConsumerGroup channel;

        Operation(GovernanceChannel.ConsumerGroup channel) {
            this.channel = channel;
        }
    }

    record Event(String eventId, String type, String workspace, String knowledgeId, long version,
                 long originSequence, long policyEpoch) {
        String reference() { return knowledgeId + "@" + version; }
    }
}
