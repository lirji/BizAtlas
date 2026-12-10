package bizatlas.v2.authority.infrastructure;

import bizatlas.v2.contracts.GovernanceWorker;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 在线权威启用可靠投递，维护命令继续执行原有的有界操作。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "bizatlas.authority.relay.enabled", havingValue = "true")
class GovernanceRelayRuntime {
    private static final Logger LOGGER = LoggerFactory.getLogger(GovernanceRelayRuntime.class);

    @Bean(initMethod = "start", destroyMethod = "close")
    GovernanceWorker governanceRelayWorker(GovernanceRelay relay, MeterRegistry metrics) {
        var failures = metrics.counter("bizatlas.governance.worker.failures", "role", "authority-relay");
        var sent = metrics.counter("bizatlas.governance.outbox.confirmed");
        var compensated = metrics.counter("bizatlas.governance.outbox.compensated");
        var escalated = metrics.counter("bizatlas.governance.outbox.manual_recovery");
        return new GovernanceWorker("authority-relay", failures::increment, running ->
                relay.follow(running, id -> sent.increment(), decision -> {
                    if (decision.automatic()) {
                        compensated.increment();
                        LOGGER.warn("治理投递耗尽，原事件已自动补投 · 事件={} · 原因={}", decision.eventId(), decision.failure());
                    } else {
                        escalated.increment();
                        LOGGER.error("治理事件等待人工补投 · 事件={} · 原因={}", decision.eventId(), decision.failure());
                    }
                }));
    }
}
