package bizatlas.v2.authority.infrastructure;

import bizatlas.v2.contracts.GovernanceWorker;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 在线权威启用可靠投递，维护命令继续执行原有的有界操作。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "bizatlas.authority.relay.enabled", havingValue = "true")
class GovernanceRelayRuntime {
    @Bean(initMethod = "start", destroyMethod = "close")
    GovernanceWorker governanceRelayWorker(GovernanceRelay relay, MeterRegistry metrics) {
        var failures = metrics.counter("bizatlas.governance.worker.failures", "role", "authority-relay");
        var sent = metrics.counter("bizatlas.governance.outbox.confirmed");
        return new GovernanceWorker("authority-relay", failures::increment, running -> relay.follow(running, id -> sent.increment()));
    }
}
