package bizatlas.v2.reconciliation;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import bizatlas.contract.error.SystemException;
import bizatlas.v2.contracts.EventSchema;
import bizatlas.v2.reconciliation.ReconciliationStore.DispatchShard;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.remoting.exception.RemotingException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.support.JdbcTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** 验证发送失败与补写重试状态同时出现时的因果回执。 */
class ReconciliationDispatchTest {
    private static final String TOPIC = "bizatlas_v2_reference_reconciliation_fixture";
    private final ObjectMapper json = new ObjectMapper();
    private final List<String> steps = new ArrayList<>();
    private final ReconciliationRequest request =
            new ReconciliationRequest(UUID.randomUUID().toString(), 81, "a".repeat(64), 175);

    @Test
    void keepsBrokerFailureWhenPostponingAlsoFails() {
        var sendFailure = new RemotingException("fixture broker unavailable");
        var store = new Store(steps, request, null);
        var producer = new Producer(steps, request, sendFailure);

        var failure = assertThrows(RemotingException.class,
                () -> ReferenceReconciliation.dispatch(store, json, producer, TOPIC, DispatchShard.ALL));

        assertSame(sendFailure, failure);
        assertArrayEquals(new Throwable[]{store.postponeFailure}, failure.getSuppressed());
        assertEquals(List.of("claim", "read", "start", "send", "postpone", "shutdown"), steps);
    }

    @Test
    void keepsLeaseLossAsPrimaryFailureAfterBrokerConfirmation() {
        var confirmationFailure = new SystemException(TaskErrorCode.LEASE_LOST);
        var store = new Store(steps, request, confirmationFailure);
        var producer = new Producer(steps, request, null);

        var failure = assertThrows(SystemException.class,
                () -> ReferenceReconciliation.dispatch(store, json, producer, TOPIC, DispatchShard.ALL));

        assertSame(confirmationFailure, failure);
        assertArrayEquals(new Throwable[]{store.postponeFailure}, failure.getSuppressed());
        assertEquals(List.of("claim", "read", "start", "send", "confirm", "postpone", "shutdown"), steps);
    }

    private static final class Producer extends DefaultMQProducer {
        private final List<String> steps;
        private final ReconciliationRequest request;
        private final RemotingException sendFailure;

        Producer(List<String> steps, ReconciliationRequest request, RemotingException sendFailure) {
            this.steps = steps;
            this.request = request;
            this.sendFailure = sendFailure;
        }

        @Override public void start() {
            steps.add("start");
        }

        @Override public SendResult send(Message message, long timeout) throws RemotingException {
            steps.add("send");
            assertEquals(TOPIC, message.getTopic());
            assertEquals(EventSchema.RECONCILIATION.type(), message.getTags());
            assertEquals(request.requestId(), message.getKeys());
            if (sendFailure != null) {
                throw sendFailure;
            }
            var result = new SendResult();
            result.setSendStatus(SendStatus.SEND_OK);
            return result;
        }

        @Override public void shutdown() {
            steps.add("shutdown");
        }
    }

    private static final class Store extends ReconciliationStore {
        private final List<String> steps;
        private final ReconciliationRequest request;
        private final Claimed claim;
        private final SystemException confirmationFailure;
        private final RuntimeException postponeFailure = new DataAccessResourceFailureException("fixture write unavailable");

        Store(List<String> steps, ReconciliationRequest request, SystemException confirmationFailure) {
            super(null, new JdbcTransactionManager());
            this.steps = steps;
            this.request = request;
            this.claim = new Claimed(request.requestId(), UUID.randomUUID().toString());
            this.confirmationFailure = confirmationFailure;
        }

        @Override Claimed claim(DispatchShard shard) {
            steps.add("claim");
            assertEquals(DispatchShard.ALL, shard);
            return claim;
        }

        @Override ReconciliationRequest request(Claimed claimed) {
            steps.add("read");
            assertEquals(claim, claimed);
            return request;
        }

        @Override void confirm(Claimed claimed) {
            steps.add("confirm");
            assertEquals(claim, claimed);
            throw confirmationFailure;
        }

        @Override void postpone(Claimed claimed) {
            steps.add("postpone");
            assertEquals(claim, claimed);
            throw postponeFailure;
        }
    }
}
