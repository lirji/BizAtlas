package bizatlas.v2.authority.infrastructure;

import bizatlas.contract.error.SystemException;

import bizatlas.contract.error.ValidationException;

import bizatlas.v2.authority.GovernanceRelayErrorCode;

import java.util.UUID;
import java.util.function.Consumer;

import bizatlas.v2.authority.GovernanceSandbox;
import bizatlas.v2.contracts.EventSchema;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.message.Message;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 将授权事务中的最小精确引用可靠送往投影。发送发生在领取事务提交以后。 */
@Component
@ConditionalOnProperty(prefix = "bizatlas.authority.relay", name = "enabled", havingValue = "true")
public class GovernanceRelay {
    private static final String TOPIC = "bizatlas_v2_knowledge_governance";
    private static final int MAX_BATCH_SIZE = 25;
    private final GovernanceRelayMapper mapper;
    private final TransactionTemplate transaction;
    private final String nameserver;
    private final String topic;
    private final ObjectMapper json = new ObjectMapper();

    GovernanceRelay(GovernanceRelayMapper mapper, TransactionTemplate transaction,
                    @Value("${spring.datasource.url}") String jdbc,
                    @Value("${BIZATLAS_V2_ROCKETMQ_NAMESERVER}") String nameserver,
                    @Value("${BIZATLAS_V2_GOVERNANCE_TOPIC:" + TOPIC + "}") String topic) {
        GovernanceSandbox.requireDatabase(jdbc);
        if (!nameserver.matches("127\\.0\\.0\\.1:[0-9]{1,5}") || !topic.matches(TOPIC + "(_[a-z0-9]{1,20})?")) {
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
        var producer = new DefaultMQProducer("bizatlas_v2_governance_outbox");
        producer.setNamesrvAddr(nameserver);
        producer.setVipChannelEnabled(false);
        producer.setRetryTimesWhenSendFailed(0);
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

    private Claim claim() {
        return transaction.execute(status -> {
            var event = mapper.ready();
            if (event == null) {
                return null;
            }
            var token = UUID.randomUUID().toString();
            if (mapper.claim(event.eventId(), token) != 1) {
                throw new SystemException(GovernanceRelayErrorCode.CLAIM_FAILED);
            }
            return new Claim(event, token);
        });
    }

    private void sendClaim(DefaultMQProducer producer, Claim claim, boolean first) throws Exception {
        var event = claim.event();
        try {
            byte[] payload = json.writeValueAsBytes(event);
            EventSchema.governance(event.type()).read(json, payload);
            if (first) {
                producer.start();
            }
            var message = new Message(topic, event.type(), event.eventId(), payload);
            if (producer.send(message, 2200).getSendStatus() != SendStatus.SEND_OK) {
                throw new SystemException(GovernanceRelayErrorCode.BROKER_CONFIRMATION_MISSING);
            }
            if (mapper.confirm(event.eventId(), claim.token()) != 1) {
                throw new SystemException(GovernanceRelayErrorCode.LEASE_LOST_AFTER_CONFIRMATION);
            }
        } catch (Exception failed) {
            try {
                mapper.retry(event.eventId(), claim.token());
            } catch (RuntimeException unavailable) {
                failed.addSuppressed(unavailable);
            }
            throw failed;
        }
    }

    private record Claim(Event event, String token) {}
    record Event(String eventId, String type, String workspace, String knowledgeId, long version,
                 long originSequence, long policyEpoch) {}
}
