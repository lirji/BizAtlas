package bizatlas.v2.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import bizatlas.contract.error.SystemException;
import bizatlas.v2.contracts.EventSchema;
import bizatlas.v2.contracts.GovernanceBatchConsumer;
import org.apache.rocketmq.client.consumer.DefaultLitePullConsumer;
import org.apache.rocketmq.client.consumer.store.RemoteBrokerOffsetStore;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.common.message.MessageQueue;
import org.apache.rocketmq.remoting.exception.RemotingException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.support.JdbcTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** 用受控消费客户端核对目录对账的确认顺序、精确位点和失败传播。 */
class ReconciliationConsumerTest {
    private static final MessageQueue FIRST_QUEUE = new MessageQueue("bizatlas_v2_reference_reconciliation", "broker-a", 0);
    private static final MessageQueue SECOND_QUEUE = new MessageQueue(FIRST_QUEUE.getTopic(), "broker-b", 0);
    private static final ReconciliationStore.ProjectionCounts MATCH = new ReconciliationStore.ProjectionCounts(175, 175);
    private final ObjectMapper json = new ObjectMapper();
    private final List<String> actions = new ArrayList<>();
    private final RecordingStore store = new RecordingStore(actions);

    @Test
    void confirmsExactNextOffsetsOnlyAfterEveryResultIsDurable() throws Exception {
        var request = request();
        var consumer = consumer(List.of(malformed(FIRST_QUEUE, 5), event(SECOND_QUEUE, 14, request),
                malformed(FIRST_QUEUE, 6)), Set.of(FIRST_QUEUE, SECOND_QUEUE));

        assertEquals(3, consume(consumer, ignored -> MATCH));
        assertEquals(List.of(DeadLetter.MALFORMED, "complete", DeadLetter.MALFORMED,
                "commit-local", "confirm-broker-a", "confirm-broker-b"), actions);
        assertEquals(Map.of(FIRST_QUEUE, 7L, SECOND_QUEUE, 15L), consumer.confirmed);
    }

    @Test
    void leavesBatchUnconfirmedUntilDependencyRecoversAndSkipsItsDurableReceipt() throws Exception {
        var first = request();
        var second = request();
        var messages = List.of(event(FIRST_QUEUE, 5, first), event(SECOND_QUEUE, 14, second));
        var failing = consumer(messages, Set.of(FIRST_QUEUE, SECOND_QUEUE));

        assertThrows(IOException.class, () -> consume(failing, current -> {
            if (current.equals(second)) {
                throw new IOException("fixture search outage");
            }
            return MATCH;
        }));
        assertEquals(List.of("complete"), actions);
        assertTrue(failing.confirmed.isEmpty());

        var retry = consumer(messages, Set.of(FIRST_QUEUE, SECOND_QUEUE));
        assertEquals(2, consume(retry, current -> {
            assertEquals(second, current);
            return MATCH;
        }));
        assertEquals(List.of(first, second), store.completed);
        assertEquals(Map.of(FIRST_QUEUE, 6L, SECOND_QUEUE, 15L), retry.confirmed);
    }

    @Test
    void doesNotAdvanceAnEmptyBatchOrAQueueNoLongerAssigned() throws Exception {
        assertEquals(0, consume(consumer(List.of(), Set.of()), ignored -> MATCH));
        assertTrue(actions.isEmpty());

        var consumer = consumer(List.of(event(FIRST_QUEUE, 5, request())), Set.of(SECOND_QUEUE));
        assertThrows(SystemException.class, () -> consume(consumer, ignored -> MATCH));
        assertEquals(List.of("complete"), actions);
        assertTrue(consumer.confirmed.isEmpty());
    }

    @Test
    void propagatesBrokerConfirmationFailureWithoutReportingBatchSuccess() throws Exception {
        var consumer = consumer(List.of(event(FIRST_QUEUE, 5, request()), event(SECOND_QUEUE, 14, request())),
                Set.of(FIRST_QUEUE, SECOND_QUEUE));
        consumer.unavailable = SECOND_QUEUE;

        assertThrows(RemotingException.class, () -> consume(consumer, ignored -> MATCH));
        assertEquals(List.of("complete", "complete", "commit-local", "confirm-broker-a"), actions);
        assertEquals(Map.of(FIRST_QUEUE, 6L), consumer.confirmed);
    }

    @Test
    void followsWhileEnabledAndStopsPollingAfterTheConfirmedBatch() throws Exception {
        var consumer = consumer(List.of(malformed(FIRST_QUEUE, 5)), Set.of(FIRST_QUEUE));
        var running = new AtomicBoolean(true);
        GovernanceBatchConsumer.follow(consumer, running::get, message -> actions.add("persisted"), receipt -> {
            assertEquals(1, receipt.acknowledged());
            actions.add("reported");
            running.set(false);
        });

        assertEquals(List.of("persisted", "commit-local", "confirm-broker-a", "reported"), actions);
        assertEquals(Map.of(FIRST_QUEUE, 6L), consumer.confirmed);
        assertEquals(1, consumer.polls);
    }

    @Test
    void scheduledReceiptDistinguishesDurableDeadLettersAndProjectionDifferences() throws Exception {
        var request = request();
        var batch = consumer(List.of(malformed(FIRST_QUEUE, 5), event(SECOND_QUEUE, 14, request)),
                Set.of(FIRST_QUEUE, SECOND_QUEUE));
        var counts = new ReconciliationStore.ProjectionCounts(175, 174);
        store.expected = counts;
        var report = ReferenceReconciliation.consumeBatchReport(batch, store, json, ignored -> counts);

        assertEquals(new ReferenceReconciliation.Consumption(2, 2), report);
        assertEquals(List.of(DeadLetter.MALFORMED, "complete", "commit-local", "confirm-broker-a", "confirm-broker-b"), actions);
        assertEquals(List.of(request), store.completed);
    }

    private int consume(RecordingConsumer consumer, ReferenceReconciliation.ProjectionCheck check) throws Exception {
        return ReferenceReconciliation.consumeBatch(consumer, store, json, check);
    }

    private RecordingConsumer consumer(List<MessageExt> messages, Set<MessageQueue> assigned) {
        return new RecordingConsumer(messages, assigned, actions);
    }

    private MessageExt event(MessageQueue queue, long offset, ReconciliationRequest request) {
        var message = message(queue, offset);
        message.setTags(EventSchema.RECONCILIATION.type());
        message.setKeys(request.requestId());
        message.setBody(json.writeValueAsBytes(request));
        return message;
    }

    private static MessageExt malformed(MessageQueue queue, long offset) {
        return message(queue, offset);
    }

    private static MessageExt message(MessageQueue queue, long offset) {
        var message = new MessageExt();
        message.setTopic(queue.getTopic());
        message.setBrokerName(queue.getBrokerName());
        message.setQueueId(queue.getQueueId());
        message.setQueueOffset(offset);
        message.setStoreHost(new InetSocketAddress("127.0.0.1", 10911));
        return message;
    }

    private static ReconciliationRequest request() {
        return new ReconciliationRequest(UUID.randomUUID().toString(), 81, "a".repeat(64), 175);
    }

    private static final class RecordingStore extends ReconciliationStore {
        private final List<ReconciliationRequest> completed = new ArrayList<>();
        private final List<String> actions;
        private ProjectionCounts expected = MATCH;

        private RecordingStore(List<String> actions) {
            super(null, new JdbcTransactionManager());
            this.actions = actions;
        }

        @Override
        boolean shouldReconcile(ReconciliationRequest request) {
            return !completed.contains(request);
        }

        @Override
        void complete(ReconciliationRequest request, ProjectionCounts counts) {
            assertEquals(expected, counts);
            completed.add(request);
            actions.add("complete");
        }

        @Override
        void deadLetter(DeadLetter letter) {
            actions.add(letter.failureCode());
        }
    }

    private static final class RecordingConsumer extends DefaultLitePullConsumer {
        private final List<MessageExt> messages;
        private final Set<MessageQueue> assigned;
        private final List<String> actions;
        private final Map<MessageQueue, Long> confirmed = new HashMap<>();
        private MessageQueue unavailable;
        private int polls;

        private RecordingConsumer(List<MessageExt> messages, Set<MessageQueue> assigned, List<String> actions) {
            this.messages = messages;
            this.assigned = assigned;
            this.actions = actions;
            setOffsetStore(new RemoteBrokerOffsetStore(null, "fixture-reconciliation") {
                @Override
                public void updateConsumeOffsetToBroker(MessageQueue queue, long next, boolean oneWay)
                        throws RemotingException {
                    assertFalse(oneWay);
                    if (queue.equals(unavailable)) {
                        throw new RemotingException("fixture broker failure");
                    }
                    confirmed.put(queue, next);
                    actions.add("confirm-" + queue.getBrokerName());
                }
            });
        }

        @Override
        public void start() {}

        @Override
        public List<MessageExt> poll(long timeout) {
            polls++;
            return messages;
        }

        @Override
        public Set<MessageQueue> assignment() {
            return assigned;
        }

        @Override
        public void commit(Map<MessageQueue, Long> offsets, boolean persist) {
            assertFalse(persist);
            actions.add("commit-local");
        }
    }
}
