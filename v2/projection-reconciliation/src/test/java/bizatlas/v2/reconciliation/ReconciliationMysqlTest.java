package bizatlas.v2.reconciliation;

import static bizatlas.v2.reconciliation.ReconciliationStore.DispatchShard.ALL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import bizatlas.v2.reconciliation.ReconciliationStore.DispatchShard;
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
            assertNull(store.claim(ALL));
            var expired = store.delivery(legacy.requestId());
            assertEquals("FAILED", expired.state());
            assertEquals("LEASE_EXPIRED", expired.lastFailureCode());
            assertEquals(8, expired.totalAttempts());

            var current = request();
            store.enqueue(current);
            for (int attempt = 1; attempt <= 8; attempt++) {
                var claimed = store.claim(ALL);
                assertNotNull(claimed);
                assertEquals(current.requestId(), claimed.requestId());
                store.postpone(claimed);
                sql.update("UPDATE reference_outbox SET available_at=UTC_TIMESTAMP(6) WHERE request_id=?", current.requestId());
            }
            assertNull(store.claim(ALL));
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
            var claimed = store.claim(ALL);
            assertNotNull(claimed);
            sql.update("UPDATE reference_outbox SET available_at=UTC_TIMESTAMP(6) WHERE request_id=?", current.requestId());
            assertThrows(IllegalStateException.class, () -> store.confirm(claimed));
            var recovered = store.claim(ALL);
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
            assertNull(store.claim(ALL));
            assertEquals(pause, store.control(paused.requestId(), pauseKey, "pause", "计划停机"));
            assertThrows(IllegalArgumentException.class, () -> store.control(paused.requestId(), pauseKey, "cancel", "计划停机"));
            store.control(paused.requestId(), UUID.randomUUID().toString(), "resume", "恢复对账");
            var dispatched = store.claim(ALL);
            assertEquals(paused.requestId(), dispatched.requestId());
            assertThrows(IllegalStateException.class, () -> store.control(paused.requestId(), UUID.randomUUID().toString(), "cancel", "已领取"));
            store.confirm(dispatched);
            store.complete(paused, new ReconciliationStore.ProjectionCounts(175, 175));

            var cancelled = request();
            store.enqueue(cancelled);
            store.control(cancelled.requestId(), UUID.randomUUID().toString(), "cancel", "跳过过时对账");
            assertEquals("CANCELLED", store.delivery(cancelled.requestId()).state());
            assertNull(store.claim(ALL));
            assertFalse(store.shouldReconcile(cancelled));
            store.complete(cancelled, new ReconciliationStore.ProjectionCounts(175, 175));
            assertEquals("CANCELLED", store.delivery(cancelled.requestId()).state());

            shardedDispatchResumesAfterResize(store, sql);
        }
    }

    /** 两个分片各领自己的请求，缩容可以接手到期租约且不能确认旧令牌。 */
    private static void shardedDispatchResumesAfterResize(ReconciliationStore store, JdbcTemplate sql) {
        var shardZero = new DispatchShard(0, 2);
        var shardOne = new DispatchShard(1, 2);
        var zero = new ReconciliationRequest("00000000-0000-0000-0000-000000000004", 81, "a".repeat(64), 175);
        var one = new ReconciliationRequest("00000000-0000-0000-0000-000000000001", 81, "a".repeat(64), 175);
        var exhausted = new ReconciliationRequest("00000000-0000-0000-0000-000000000002", 81, "a".repeat(64), 175);
        store.enqueue(one);
        store.enqueue(exhausted);
        sql.update("""
                UPDATE reference_outbox SET attempt_count=8,total_attempts=8,available_at=UTC_TIMESTAMP(6)
                WHERE request_id=?
                """, exhausted.requestId());
        assertNull(store.claim(shardZero));
        assertNull(store.delivery(exhausted.requestId()).failedAt());
        var previous = store.claim(shardOne);
        assertNotNull(previous);
        assertEquals(one.requestId(), previous.requestId());
        assertEquals("LEASE_EXPIRED", store.delivery(exhausted.requestId()).lastFailureCode());

        store.enqueue(zero);
        var independent = store.claim(shardZero);
        assertNotNull(independent);
        assertEquals(zero.requestId(), independent.requestId());
        store.confirm(independent);
        assertNull(store.claim(ALL));

        sql.update("UPDATE reference_outbox SET available_at=UTC_TIMESTAMP(6) WHERE request_id=?", one.requestId());
        var recovered = store.claim(ALL);
        assertNotNull(recovered);
        assertEquals(one.requestId(), recovered.requestId());
        assertThrows(IllegalStateException.class, () -> store.confirm(previous));
        store.confirm(recovered);
        assertEquals("PUBLISHED", store.delivery(one.requestId()).state());
        assertEquals(2, store.delivery(one.requestId()).totalAttempts());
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
