package bizatlas.v2.graph;

import bizatlas.contract.error.ValidationException;

import java.util.function.Consumer;
import org.neo4j.driver.Session;
import org.apache.rocketmq.client.consumer.DefaultLitePullConsumer;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.MessageExt;
import tools.jackson.databind.ObjectMapper;

import bizatlas.v2.contracts.GovernanceBatchConsumer;
import bizatlas.v2.contracts.GovernanceChannel;
import bizatlas.v2.contracts.GovernanceDeadLetter;

/** 发布与撤回各自使用消费位点，只有按权威收敛或确认幂等后才提交。 */
final class GraphGovernanceFeed {
    private final ObjectMapper json;
    private final String namespace;

    GraphGovernanceFeed(ObjectMapper json, String namespace) {
        this.json = json;
        this.namespace = namespace;
    }

    /** 空批等待新消息，异常批次保留原位点等待重试。 */
    int consume(Session session, Operation operation, int polls, Handler handler,
                Consumer<GovernanceBatchConsumer.BatchReceipt> confirmed) throws Exception {
        String nameserver = System.getenv(GovernanceChannel.NAMESERVER_ENV);
        String topic = System.getenv().getOrDefault(GovernanceChannel.TOPIC_ENV, GovernanceChannel.TOPIC);
        if (!GovernanceChannel.allowed(nameserver, topic)) {
            throw new ValidationException(GraphErrorCode.MQ_CONFIGURATION_INVALID);
        }
        var group = operation.channel.nameFor(namespace);
        var consumer = new DefaultLitePullConsumer(group);
        consumer.setNamesrvAddr(nameserver);
        consumer.setVipChannelEnabled(false);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.setAutoCommit(false);
        consumer.setPullBatchSize(4);
        var schema = operation.channel.schema();
        consumer.subscribe(topic, schema.type());
        try {
            var journal = GovernanceChannel.journalEnabled() ? new GraphGovernanceFailures(session, json) : null;
            var processing = GovernanceDeadLetter.isolate(group, schema, message -> decode(message, operation),
                    handler::apply, journal == null ? null : journal::save);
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
