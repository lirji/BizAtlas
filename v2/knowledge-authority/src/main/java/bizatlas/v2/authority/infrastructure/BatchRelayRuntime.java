package bizatlas.v2.authority.infrastructure;

import java.time.Duration;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.message.Message;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionTemplate;

import bizatlas.contract.error.SystemException;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.GovernanceRelayErrorCode;
import bizatlas.v2.authority.GovernanceSandbox;
import bizatlas.v2.contracts.EventSchema;
import bizatlas.v2.contracts.ExplorationBatchEvent;
import bizatlas.v2.contracts.GovernanceChannel;
import bizatlas.v2.contracts.GovernanceWorker;
import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.ObjectMapper;

/** 批次出箱沿权威服务原有 Broker 和治理后台运行方式可靠投递。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "bizatlas.authority.batch-release.publish-enabled", havingValue = "true")
class BatchRelayRuntime {
    private static final long CHECK_INTERVAL_NANOS = Duration.ofSeconds(5).toNanos();

    @Bean(initMethod = "start", destroyMethod = "close")
    GovernanceWorker explorationBatchRelay(BatchDeliveryMapper mapper, TransactionTemplate transactions, ObjectMapper json,
            MeterRegistry metrics, @Value("${spring.datasource.url}") String jdbc,
            @Value("${" + GovernanceChannel.NAMESERVER_ENV + "}") String nameserver,
            @Value("${" + GovernanceChannel.TOPIC_ENV + ":" + GovernanceChannel.TOPIC + "}") String topic) {
        GovernanceSandbox.requireDatabase(jdbc);
        if (!GovernanceChannel.allowed(nameserver, topic)) {
            throw new ValidationException(GovernanceRelayErrorCode.MQ_CONFIGURATION_INVALID);
        }
        var failures = metrics.counter("bizatlas.governance.worker.failures", "role", "authority-batch-relay");
        var sent = metrics.counter("bizatlas.governance.batch.outbox.confirmed");
        var redriven = metrics.counter("bizatlas.governance.batch.outbox.compensated");
        return new GovernanceWorker("authority-batch-relay", failures::increment, running ->
                send(mapper, transactions, json, nameserver, topic, running, sent::increment, redriven::increment));
    }

    private void send(BatchDeliveryMapper mapper, TransactionTemplate transactions, ObjectMapper json, String nameserver,
                      String topic, BooleanSupplier running, Runnable sent, Runnable redriven) throws Exception {
        var producer = new DefaultMQProducer(GovernanceChannel.BATCH_PRODUCER);
        producer.setNamesrvAddr(nameserver);
        producer.setVipChannelEnabled(false);
        producer.setRetryTimesWhenSendFailed(0);
        try {
            producer.start();
            long nextCompensation = 0;
            while (running.getAsBoolean() && !Thread.currentThread().isInterrupted()) {
                long now = System.nanoTime();
                if (nextCompensation == 0 || now - nextCompensation >= 0) {
                    nextCompensation = now + CHECK_INTERVAL_NANOS;
                    if (mapper.compensateOnce() == 1) redriven.run();
                }
                var claim = transactions.execute(status -> {
                    var id = mapper.claimable();
                    if (id == null) return null;
                    var lease = UUID.randomUUID().toString();
                    if (mapper.claim(id, lease) != 1) {
                        throw new SystemException(GovernanceRelayErrorCode.CLAIM_FAILED);
                    }
                    return new Claim(mapper.findEvent(id), lease);
                });
                if (claim == null) {
                    Thread.sleep(Duration.ofSeconds(1));
                    continue;
                }
                sendClaim(producer, mapper, json, topic, claim);
                sent.run();
            }
        } finally {
            producer.shutdown();
        }
    }

    private void sendClaim(DefaultMQProducer producer, BatchDeliveryMapper mapper, ObjectMapper json, String topic,
                           Claim claim) throws Exception {
        var event = claim.event();
        try {
            byte[] payload = json.writeValueAsBytes(event);
            EventSchema.governance(event.type()).read(json, payload);
            var receipt = producer.send(new Message(topic, event.type(), event.eventId(), payload), 2200);
            if (receipt.getSendStatus() != SendStatus.SEND_OK || receipt.getMsgId() == null) {
                throw new SystemException(GovernanceRelayErrorCode.BROKER_CONFIRMATION_MISSING);
            }
            if (mapper.sent(event.eventId(), claim.lease(), receipt.getMsgId()) != 1) {
                throw new SystemException(GovernanceRelayErrorCode.LEASE_LOST_AFTER_CONFIRMATION);
            }
        } catch (Exception failed) {
            try {
                mapper.retry(event.eventId(), claim.lease());
            } catch (RuntimeException unavailable) {
                failed.addSuppressed(unavailable);
            }
            throw failed;
        }
    }

    record Claim(ExplorationBatchEvent event, String lease) {}
}
