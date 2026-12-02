package bizatlas.v2.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** 在一次性 MySQL 上验证真实 Flyway 升级和 JDBC 事务。 */
@Testcontainers(disabledWithoutDocker = true)
class ReconciliationMysqlTest {
    @Container
    private static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4.11")
            .withDatabaseName("bizatlas_v2_reconciliation_test")
            .withCommand("--innodb-buffer-pool-size=64M", "--max-connections=32");

    @Test
    void upgradePreservesAttemptsAndReplayRecoversSingleReceipt() throws Exception {
        var legacy = request();
        try (var baseline = start("1")) {
            var original = baseline.getBean(ReconciliationStore.class);
            original.enqueue(legacy);
            baseline.getBean(JdbcTemplate.class).update("""
                    UPDATE reference_outbox SET attempt_count=8,lease_token=?,available_at=UTC_TIMESTAMP(6)
                    WHERE request_id=?
                    """, UUID.randomUUID().toString(), legacy.requestId());
        }

        try (var upgraded = start("latest")) {
            var store = upgraded.getBean(ReconciliationStore.class);
            var sql = upgraded.getBean(JdbcTemplate.class);
            assertNull(store.claim());
            var expired = store.delivery(legacy.requestId());
            assertEquals("FAILED", expired.state());
            assertEquals("LEASE_EXPIRED", expired.lastFailureCode());
            assertEquals(8, expired.totalAttempts());

            var current = request();
            store.enqueue(current);
            for (int attempt = 1; attempt <= 8; attempt++) {
                var claimed = store.claim();
                assertNotNull(claimed);
                assertEquals(current.requestId(), claimed.requestId());
                store.postpone(claimed);
                sql.update("UPDATE reference_outbox SET available_at=UTC_TIMESTAMP(6) WHERE request_id=?", current.requestId());
            }
            assertNull(store.claim());
            var failed = store.delivery(current.requestId());
            assertEquals("FAILED", failed.state());
            assertEquals("DISPATCH_ERROR", failed.lastFailureCode());
            assertEquals(8, failed.totalAttempts());

            var operation = UUID.randomUUID().toString();
            var reason = "对账集成测试补投";
            try (var workers = Executors.newFixedThreadPool(2)) {
                var first = workers.submit(() -> store.replay(current.requestId(), operation, reason));
                var second = workers.submit(() -> store.replay(current.requestId(), operation, reason));
                assertEquals(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
            }
            assertThrows(IllegalArgumentException.class, () -> store.replay(current.requestId(), operation, "不同原因"));
            assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM reference_outbox_replay", Integer.class));
            var claimed = store.claim();
            assertNotNull(claimed);
            sql.update("UPDATE reference_outbox SET available_at=UTC_TIMESTAMP(6) WHERE request_id=?", current.requestId());
            assertThrows(IllegalStateException.class, () -> store.confirm(claimed));
            var recovered = store.claim();
            assertNotNull(recovered);
            store.confirm(recovered);
            store.complete(current, new ReconciliationStore.ProjectionCounts(175, 175));
            var completed = store.delivery(current.requestId());
            assertEquals("COMPLETED", completed.state());
            assertEquals(10, completed.totalAttempts());
            assertEquals(1, completed.replayGeneration());

            var paused = request();
            store.enqueue(paused);
            var pauseKey = UUID.randomUUID().toString();
            var pause = store.control(paused.requestId(), pauseKey, "pause", "计划停机");
            assertEquals("PAUSED", store.delivery(paused.requestId()).state());
            assertNull(store.claim());
            assertEquals(pause, store.control(paused.requestId(), pauseKey, "pause", "计划停机"));
            assertThrows(IllegalArgumentException.class, () -> store.control(paused.requestId(), pauseKey, "cancel", "计划停机"));
            store.control(paused.requestId(), UUID.randomUUID().toString(), "resume", "恢复对账");
            var dispatched = store.claim();
            assertEquals(paused.requestId(), dispatched.requestId());
            assertThrows(IllegalStateException.class, () -> store.control(paused.requestId(), UUID.randomUUID().toString(), "cancel", "已领取"));
            store.confirm(dispatched);
            store.complete(paused, new ReconciliationStore.ProjectionCounts(175, 175));

            var cancelled = request();
            store.enqueue(cancelled);
            store.control(cancelled.requestId(), UUID.randomUUID().toString(), "cancel", "跳过过时对账");
            assertEquals("CANCELLED", store.delivery(cancelled.requestId()).state());
            assertNull(store.claim());
            assertFalse(store.shouldReconcile(cancelled));
            store.complete(cancelled, new ReconciliationStore.ProjectionCounts(175, 175));
            assertEquals("CANCELLED", store.delivery(cancelled.requestId()).state());
        }
    }

    private static ReconciliationRequest request() {
        return new ReconciliationRequest(UUID.randomUUID().toString(), 81, "a".repeat(64), 175);
    }

    private static ConfigurableApplicationContext start(String target) {
        return new SpringApplicationBuilder(ReferenceReconciliation.class).web(WebApplicationType.NONE).run(
                "--spring.datasource.url=" + MYSQL.getJdbcUrl(), "--spring.datasource.username=" + MYSQL.getUsername(),
                "--spring.datasource.password=" + MYSQL.getPassword(), "--spring.flyway.target=" + target);
    }
}
