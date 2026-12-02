package bizatlas.v2.authority.infrastructure;

import java.util.UUID;

import bizatlas.v2.authority.GovernanceSandbox;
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
            throw new IllegalArgumentException("治理事件演练只使用隔离回环消息服务");
        }
        this.mapper = mapper;
        this.transaction = transaction;
        this.nameserver = nameserver;
        this.topic = topic;
    }

    /** 单次命令领取一条，确认失败保留可重试状态。并发领取不得覆盖已有租约。 */
    public void sendNext() throws Exception {
        var claim = transaction.execute(status -> {
            var event = mapper.ready();
            if (event == null) {
                return null;
            }
            var token = UUID.randomUUID().toString();
            if (mapper.claim(event.eventId(), token) != 1) {
                throw new IllegalStateException("治理事件领取异常");
            }
            return new Claim(event, token);
        });
        if (claim == null) {
            return;
        }
        var event = claim.event();
        var producer = new DefaultMQProducer("bizatlas_v2_governance_outbox");
        producer.setNamesrvAddr(nameserver);
        producer.setVipChannelEnabled(false);
        producer.setRetryTimesWhenSendFailed(0);
        try {
            producer.start();
            var message = new Message(topic, event.type(), event.eventId(), json.writeValueAsBytes(event));
            if (producer.send(message, 2200).getSendStatus() != SendStatus.SEND_OK) {
                throw new IllegalStateException("消息服务未确认治理事件");
            }
            if (mapper.confirm(event.eventId(), claim.token()) != 1) {
                throw new IllegalStateException("消息服务确认后治理租约已变化");
            }
            System.out.println(event.eventId());
        } catch (Exception failed) {
            mapper.retry(event.eventId(), claim.token());
            throw failed;
        } finally {
            producer.shutdown();
        }
    }

    private record Claim(Event event, String token) {}
    record Event(String eventId, String type, String workspace, String knowledgeId, long version,
                 long originSequence, long policyEpoch) {}
}
