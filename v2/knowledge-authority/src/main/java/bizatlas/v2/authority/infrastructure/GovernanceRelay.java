package bizatlas.v2.authority.infrastructure;

import bizatlas.contract.error.SystemException;

import bizatlas.contract.error.ValidationException;

import bizatlas.v2.authority.GovernanceRelayErrorCode;

import java.time.Duration;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import bizatlas.v2.authority.GovernanceSandbox;
import bizatlas.v2.contracts.EventSchema;
import bizatlas.v2.contracts.GovernanceChannel;
import bizatlas.v2.contracts.GovernanceDeadLetter;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.message.Message;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** 将授权事务中的最小精确引用可靠送往投影。发送发生在领取事务提交以后。 */
@Component
@ConditionalOnProperty(prefix = "bizatlas.authority.relay", name = "enabled", havingValue = "true")
public class GovernanceRelay {
    private static final int MAX_BATCH_SIZE = 25;
    private static final Duration IDLE_DELAY = Duration.ofSeconds(1);
    private static final long COMPENSATION_INTERVAL_NANOS = Duration.ofSeconds(5).toNanos();
    private static final int REPLAY_REASON_LIMIT = 200;
    private static final String REPLAY_COMMAND_PROPERTY = "bizatlasReplayCommand";
    private final GovernanceRelayMapper mapper;
    private final TransactionTemplate transaction;
    private final String nameserver;
    private final String topic;
    private final ObjectMapper json = new ObjectMapper();

    GovernanceRelay(GovernanceRelayMapper mapper, TransactionTemplate transaction,
                    @Value("${spring.datasource.url}") String jdbc,
                    @Value("${" + GovernanceChannel.NAMESERVER_ENV + "}") String nameserver,
                    @Value("${" + GovernanceChannel.TOPIC_ENV + ":" + GovernanceChannel.TOPIC + "}") String topic) {
        GovernanceSandbox.requireDatabase(jdbc);
        if (!GovernanceChannel.allowed(nameserver, topic)) {
            throw new ValidationException(GovernanceRelayErrorCode.MQ_CONFIGURATION_INVALID);
        }
        this.mapper = mapper;
        this.transaction = transaction;
        this.nameserver = nameserver;
        this.topic = topic;
    }

    /** 有界批次共用连接。逐条持久化回执，失败后已确认的事件可从数据库回读。 */
    public void send(int limit, Consumer<String> acknowledged) throws Exception {
        if (limit < 1 || limit > MAX_BATCH_SIZE) {
            throw new ValidationException(GovernanceRelayErrorCode.BATCH_SIZE_OUT_OF_RANGE);
        }
        var producer = producer();
        try {
            for (int sent = 0; sent < limit; sent++) {
                var claim = claim();
                if (claim == null) {
                    return;
                }
                sendClaim(producer, claim, sent == 0);
                acknowledged.accept(claim.event().eventId());
            }
        } finally {
            producer.shutdown();
        }
    }

    /** 正常服务复用一个 MQ 生产客户端。无积压时短暂让出数据库连接。 */
    void follow(BooleanSupplier running, Consumer<String> acknowledged, Consumer<Compensation> observed) throws Exception {
        var producer = producer();
        boolean started = false;
        long previousCheck = System.nanoTime() - COMPENSATION_INTERVAL_NANOS;
        try {
            while (running.getAsBoolean() && !Thread.currentThread().isInterrupted()) {
                long now = System.nanoTime();
                if (now - previousCheck >= COMPENSATION_INTERVAL_NANOS) {
                    previousCheck = now;
                    var decision = compensate();
                    if (decision != null) observed.accept(decision);
                }
                var claim = claim();
                if (claim == null) {
                    Thread.sleep(IDLE_DELAY);
                    continue;
                }
                sendClaim(producer, claim, !started);
                started = true;
                acknowledged.accept(claim.event().eventId());
            }
        } finally {
            producer.shutdown();
        }
    }

    /** 回放只取已确认的权威事件。原 UUID、正文及出箱记录保持可用于下游幂等核对。 */
    public ReplayReceipt replay(String eventId, String commandId, String reason) throws Exception {
        String note = validateOperatorCommand(eventId, commandId, reason);
        var lease = UUID.randomUUID().toString();
        var request = transaction.execute(status -> {
            if (mapper.published(eventId) == null) {
                throw new ValidationException(GovernanceRelayErrorCode.REPLAY_EVENT_NOT_FOUND);
            }
            mapper.registerReplay(commandId, eventId, topic, note);
            var row = mapper.replay(commandId);
            if (!eventId.equals(row.eventId()) || !topic.equals(row.targetTopic()) || !note.equals(row.reason())) {
                throw new ValidationException(GovernanceRelayErrorCode.REPLAY_COMMAND_CONFLICT);
            }
            if (row.brokerMessageId() == null && mapper.claimReplay(commandId, lease) != 1) {
                throw new SystemException(GovernanceRelayErrorCode.REPLAY_ALREADY_RUNNING);
            }
            return row;
        });
        if (request.brokerMessageId() != null) {
            return new ReplayReceipt(commandId, eventId, topic, request.brokerMessageId());
        }
        var producer = producer();
        try {
            var event = mapper.published(eventId);
            if (event == null) {
                throw new ValidationException(GovernanceRelayErrorCode.REPLAY_EVENT_NOT_FOUND);
            }
            var message = message(event);
            message.putUserProperty(REPLAY_COMMAND_PROPERTY, commandId);
            producer.start();
            var brokerId = sendMessage(producer, message);
            if (mapper.confirmReplay(commandId, lease, brokerId) != 1) {
                throw new SystemException(GovernanceRelayErrorCode.LEASE_LOST_AFTER_CONFIRMATION);
            }
            return new ReplayReceipt(commandId, eventId, topic, brokerId);
        } catch (Exception failed) {
            // 发送、确认及输入校验共用租约。失败先释放租约，再保留原始异常供运维回查。
            try {
                mapper.releaseReplay(commandId, lease);
            } catch (RuntimeException unavailable) {
                failed.addSuppressed(unavailable);
            }
            throw failed;
        } finally {
            producer.shutdown();
        }
    }

    /** 恢复正常发送资格与保存审计共用事务，正常投递器随后负责 Broker 确认。 */
    public RecoveryReceipt recover(String eventId, String commandId, String reason) {
        String note = validateOperatorCommand(eventId, commandId, reason);
        return transaction.execute(status -> {
            mapper.registerRecovery(commandId, eventId, note);
            var existing = mapper.recovery(commandId);
            if (!eventId.equals(existing.eventId()) || !note.equals(existing.reason())) {
                throw new ValidationException(GovernanceRelayErrorCode.RECOVERY_COMMAND_CONFLICT);
            }
            if (existing.previousAttempts() != null) {
                return existing;
            }
            Integer attempts = mapper.exhaustedAttempts(eventId, DeliveryFailure.EVENT_INVALID.code);
            if (attempts == null) {
                throw new ValidationException(GovernanceRelayErrorCode.RECOVERY_NOT_ELIGIBLE);
            }
            if (mapper.requeueExhausted(eventId, attempts) != 1 || mapper.finishRecovery(commandId, attempts) != 1) {
                throw new SystemException(GovernanceRelayErrorCode.RECOVERY_WRITE_FAILED);
            }
            return new RecoveryReceipt(commandId, eventId, note, attempts);
        });
    }

    /** 锁定到期事件后持久化唯一的补偿决定。发送和确认仍由常规投递执行。 */
    Compensation compensate() {
        return transaction.execute(status -> {
            var delivery = mapper.exhaustedDelivery(DeliveryFailure.EVENT_INVALID.code);
            if (delivery == null) return null;
            boolean automatic = !delivery.compensated() && !DeliveryFailure.EVENT_INVALID.code.equals(delivery.failureCode());
            String cause = delivery.failureCode() == null ? DeliveryFailure.LEASE_EXPIRED.code : delivery.failureCode();
            int rows = automatic ? mapper.requeueAutomatically(delivery.eventId(), delivery.attempts())
                    : mapper.requireManualRecovery(delivery.eventId(), cause);
            if (rows != 1) {
                throw new SystemException(GovernanceRelayErrorCode.RECOVERY_WRITE_FAILED);
            }
            return new Compensation(delivery.eventId(), cause, automatic);
        });
    }

    private String validateOperatorCommand(String eventId, String commandId, String reason) {
        if (GovernanceChannel.TOPIC.equals(topic) || !GovernanceDeadLetter.uuid(eventId) || !GovernanceDeadLetter.uuid(commandId)
                || reason == null || reason.isBlank() || reason.length() > REPLAY_REASON_LIMIT
                || reason.codePoints().anyMatch(Character::isISOControl)) {
            throw new ValidationException(GovernanceRelayErrorCode.REPLAY_INPUT_INVALID);
        }
        return reason.strip();
    }

    /** 在短事务中领取待发送事件，将临时令牌用作发送回执和重试登记的所有权凭证。 */
    private Claim claim() {
        return transaction.execute(status -> {
            var event = mapper.ready(DeliveryFailure.EVENT_INVALID.code);
            if (event == null) {
                return null;
            }
            var token = UUID.randomUUID().toString();
            if (mapper.claim(event.eventId(), token, DeliveryFailure.EVENT_INVALID.code) != 1) {
                throw new SystemException(GovernanceRelayErrorCode.CLAIM_FAILED);
            }
            return new Claim(event, token);
        });
    }

    private void sendClaim(DefaultMQProducer producer, Claim claim, boolean first) throws Exception {
        var event = claim.event();
        try {
            var message = message(event);
            if (first) {
                producer.start();
            }
            sendMessage(producer, message);
            // Broker 应答与数据库确认是两个步骤。租约失效时不能由旧发送者覆盖新领取状态。
            if (mapper.confirm(event.eventId(), claim.token()) != 1) {
                throw new SystemException(GovernanceRelayErrorCode.LEASE_LOST_AFTER_CONFIRMATION);
            }
        } catch (Exception failed) {
            try {
                var reason = failed instanceof ValidationException || failed instanceof JacksonException
                        ? DeliveryFailure.EVENT_INVALID : DeliveryFailure.DELIVERY_UNCONFIRMED;
                mapper.retry(event.eventId(), claim.token(), reason.code);
            } catch (RuntimeException unavailable) {
                failed.addSuppressed(unavailable);
            }
            throw failed;
        }
    }

    private DefaultMQProducer producer() {
        var producer = new DefaultMQProducer(GovernanceChannel.PRODUCER);
        producer.setNamesrvAddr(nameserver);
        producer.setVipChannelEnabled(false);
        producer.setRetryTimesWhenSendFailed(0);
        return producer;
    }

    private Message message(Event event) {
        byte[] payload = json.writeValueAsBytes(event);
        EventSchema.governance(event.type()).read(json, payload);
        return new Message(topic, event.type(), event.eventId(), payload);
    }

    private String sendMessage(DefaultMQProducer producer, Message message) throws Exception {
        var confirmation = producer.send(message, 2200);
        if (confirmation.getSendStatus() != SendStatus.SEND_OK || confirmation.getMsgId() == null) {
            throw new SystemException(GovernanceRelayErrorCode.BROKER_CONFIRMATION_MISSING);
        }
        return confirmation.getMsgId();
    }

    /** 稳定编码与持久化字段一致，日志只输出失败分类及事件 UUID。 */
    enum DeliveryFailure {
        DELIVERY_UNCONFIRMED("DELIVERY_UNCONFIRMED"),
        EVENT_INVALID("EVENT_INVALID"),
        LEASE_EXPIRED("LEASE_EXPIRED");

        final String code;

        DeliveryFailure(String code) {
            this.code = code;
        }
    }
    record ExhaustedDelivery(String eventId, int attempts, boolean compensated, String failureCode) {}
    record Compensation(String eventId, String failure, boolean automatic) {}
    private record Claim(Event event, String token) {}
    record Event(String eventId, String type, String workspace, String knowledgeId, long version,
                 long originSequence, long policyEpoch) {}
    record Replay(String commandId, String eventId, String targetTopic, String reason, String brokerMessageId) {}
    public record ReplayReceipt(String commandId, String eventId, String targetTopic, String brokerMessageId) {}
    public record RecoveryReceipt(String commandId, String eventId, String reason, Integer previousAttempts) {}
}
