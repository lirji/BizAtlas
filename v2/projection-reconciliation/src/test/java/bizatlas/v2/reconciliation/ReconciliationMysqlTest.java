package bizatlas.v2.reconciliation;

import static bizatlas.v2.reconciliation.ReconciliationStore.DispatchShard.ALL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import bizatlas.v2.reconciliation.PublicationChecks.Counts;
import bizatlas.v2.reconciliation.PublicationChecks.Recheck;
import bizatlas.v2.reconciliation.ReconciliationStore.DispatchShard;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** 在一次性 MySQL 上验证真实 Flyway 升级和 JDBC 事务。 */
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ReconciliationMysqlTest {
    @Container
    private static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4.11")
            .withDatabaseName("bizatlas_v2_reconciliation_test")
            .withCommand("--innodb-buffer-pool-size=64M", "--max-connections=32");

    @Test
    @Order(1)
    void upgradePreservesAttemptsAndReplayRecoversSingleReceipt() throws Exception {
        var legacy = request();
        try (var baseline = start("1")) {
            var original = baseline.getBean(ReconciliationStore.class);
            original.enqueue(legacy);
            baseline.getBean(JdbcTemplate.class).update("""
                    UPDATE reference_outbox SET attempt_count=8,lease_token=?,available_at=DATE_SUB(UTC_TIMESTAMP(6),INTERVAL 1 MINUTE)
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
                sql.update("UPDATE reference_outbox SET available_at=DATE_SUB(UTC_TIMESTAMP(6),INTERVAL 1 MINUTE) WHERE request_id=?", current.requestId());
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
            sql.update("UPDATE reference_outbox SET available_at=DATE_SUB(UTC_TIMESTAMP(6),INTERVAL 1 MINUTE) WHERE request_id=?", current.requestId());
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
                UPDATE reference_outbox SET attempt_count=8,total_attempts=8,available_at=DATE_SUB(UTC_TIMESTAMP(6),INTERVAL 1 MINUTE)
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

        sql.update("UPDATE reference_outbox SET available_at=DATE_SUB(UTC_TIMESTAMP(6),INTERVAL 1 MINUTE) WHERE request_id=?", one.requestId());
        var recovered = store.claim(ALL);
        assertNotNull(recovered);
        assertEquals(one.requestId(), recovered.requestId());
        assertThrows(IllegalStateException.class, () -> store.confirm(previous));
        store.confirm(recovered);
        assertEquals("PUBLISHED", store.delivery(one.requestId()).state());
        assertEquals(2, store.delivery(one.requestId()).totalAttempts());
    }

    /** 受限数据库账号仅获得单行视图的 SELECT，在真实库中模拟同窗切换、回滚及跨重启补偿。 */
    @Test
    @Order(2)
    void checksPinPublishedInputAcrossSwitchRollbackAndRestart() throws Exception {
        Instant now = Instant.parse("2026-12-15T00:53:42Z");
        String event = UUID.randomUUID().toString();
        var command = new Recheck(UUID.randomUUID().toString(), event, 900, 900 * 113L, "ops", "演练缺口");
        String request;
        try (var context = start("latest")) {
            var checks = context.getBean(PublicationChecks.class);
            var sql = context.getBean(JdbcTemplate.class);
            sql.execute("""
                    CREATE TABLE fixture (manifest_id BIGINT, release_no INT, event_id CHAR(36), batch_sha CHAR(64),
                        search_sha CHAR(64), expected_cards INT, policy_epoch BIGINT, verified_components INT, head_epoch BIGINT)
                    """);
            var result = MYSQL.execInContainer("sh", "-ec", "MYSQL_PWD=\"$MYSQL_ROOT_PASSWORD\" mysql -uroot -e \"$1\"",
                    "sh", """
                    CREATE DATABASE bizatlas_v2_governance_sandbox_acceptance;
                    CREATE VIEW bizatlas_v2_governance_sandbox_acceptance.reconciliation_head AS
                        SELECT * FROM bizatlas_v2_reconciliation_test.fixture;
                    GRANT SELECT ON bizatlas_v2_governance_sandbox_acceptance.reconciliation_head TO 'test'@'%';
                    """);
            assertEquals(0, result.getExitCode(), result.getStderr());
            assertThrows(IllegalArgumentException.class, checks::current);
            sql.update("INSERT INTO fixture VALUES (86,83,?,?,?,2407,83,3,83)", event, "a".repeat(64), "b".repeat(64));
            assertThrows(IllegalArgumentException.class, () -> checks.schedule(checks.current(), now));
            sql.update("UPDATE fixture SET verified_components=4");
            var original = checks.current();
            try (var workers = Executors.newFixedThreadPool(2)) {
                var first = workers.submit(() -> checks.schedule(original, now));
                var second = workers.submit(() -> checks.schedule(original, now));
                first.get(15, TimeUnit.SECONDS);
                second.get(15, TimeUnit.SECONDS);
            }
            assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM publication_reconciliation", Integer.class));
            assertTrue(checks.runOne(frozen -> {
                assertEquals(original, frozen);
                sql.update("UPDATE fixture SET manifest_id=87,release_no=84,event_id=?,head_epoch=84", UUID.randomUUID().toString());
                return new Counts(2407, true);
            }).endsWith("SUPERSEDED"));
            checks.schedule(checks.current(), now);
            assertTrue(checks.runOne(head -> new Counts(2407, true)).endsWith("MATCHED"));
            sql.update("UPDATE fixture SET manifest_id=86,release_no=83,event_id=?,head_epoch=85", event);
            checks.schedule(checks.current(), now);
            assertThrows(IllegalStateException.class, () -> checks.runOne(head -> new Counts(2407, false)));
            assertEquals(1, sql.queryForObject("SELECT COUNT(*) FROM publication_reconciliation WHERE state='DIVERGENT'", Integer.class));
            try (var workers = Executors.newFixedThreadPool(2)) {
                var first = workers.submit(() -> checks.recheck(command, now));
                var second = workers.submit(() -> checks.recheck(command, now));
                request = first.get(15, TimeUnit.SECONDS);
                assertEquals(request, second.get(15, TimeUnit.SECONDS));
            }
            assertThrows(IOException.class, () -> checks.runOne(head -> { throw new IOException("断开索引连接"); }));
            assertEquals("", checks.runOne(head -> new Counts(2407, true)));
            sql.update("UPDATE publication_reconciliation SET available_at=DATE_SUB(UTC_TIMESTAMP(6),INTERVAL 1 MINUTE) WHERE request_id=?", request);
        }
        try (var restarted = start("latest")) {
            var checks = restarted.getBean(PublicationChecks.class);
            var sql = restarted.getBean(JdbcTemplate.class);
            assertThrows(IllegalStateException.class, () -> checks.runOne(head -> {
                sql.update("UPDATE publication_reconciliation SET available_at=DATE_SUB(UTC_TIMESTAMP(6),INTERVAL 1 MINUTE) WHERE request_id=?", request);
                assertTrue(checks.runOne(retry -> new Counts(2407, true)).endsWith("MATCHED"));
                return new Counts(0, false);
            }));
            assertEquals(1, sql.queryForObject("""
                    SELECT COUNT(*) FROM publication_reconciliation
                    WHERE command_id IS NOT NULL AND state='MATCHED' AND attempts=3 AND slot_utc>gap_end
                    """, Integer.class));
            sql.update("UPDATE fixture SET event_id=?,manifest_id=88", UUID.randomUUID().toString());
            assertEquals(request, checks.recheck(command, now));
            assertThrows(IllegalArgumentException.class, () -> checks.recheck(new Recheck(
                    command.commandId(), event, 900, command.gapEnd(), "ops", "变更事由"), now));
            assertThrows(IllegalArgumentException.class, () -> checks.recheck(new Recheck(
                    UUID.randomUUID().toString(), event, 900, command.gapEnd(), "ops", "旧事件"), now));
            assertEquals(4, sql.queryForObject("SELECT COUNT(*) FROM publication_reconciliation", Integer.class));
            checks.schedule(checks.current(), now);
            for (int attempt = 1; attempt <= 5; attempt++) {
                assertThrows(IOException.class, () -> checks.runOne(head -> { throw new IOException("持续断线"); }));
                sql.update("UPDATE publication_reconciliation SET available_at=DATE_SUB(UTC_TIMESTAMP(6),INTERVAL 1 MINUTE) WHERE state='RUNNING'");
            }
            assertEquals("", checks.runOne(head -> new Counts(2407, true)));
            assertEquals(1, sql.queryForObject("""
                    SELECT COUNT(*) FROM publication_reconciliation
                    WHERE state='FAILED' AND attempts=5 AND completed_at IS NOT NULL
                    """, Integer.class));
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
