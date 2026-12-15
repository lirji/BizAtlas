package bizatlas.v2.reconciliation;

import java.io.IOException;
import java.time.Instant;

import bizatlas.contract.error.ValidationException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReconciliationSchedulerTest {
    @Test
    void bindsPeriodicRequestToOnlyOneFifteenMinuteWindow() {
        Instant start = Instant.parse("2026-12-05T09:00:00Z");
        var head = new PublicationHead(86, 83, null, null, null, null, null, 0, 83);
        String first = ReconciliationScheduler.dailyRequestId(start, head);
        assertNotEquals(first, ReconciliationScheduler.dailyRequestId(start,
                new PublicationHead(86, 83, null, null, null, null, null, 0, 85)));
        assertEquals(first, ReconciliationScheduler.dailyRequestId(start.plusSeconds(899), head));
        assertNotEquals(first, ReconciliationScheduler.dailyRequestId(start.plusSeconds(900), head));
        assertTrue(ReconciliationScheduler.dailyMode("daily-r81"));
        assertTrue(ReconciliationScheduler.dailyMode("daily-current"));
        assertFalse(ReconciliationScheduler.dailyMode(""));
        assertThrows(ValidationException.class, () -> ReconciliationScheduler.dailyMode("custom-snapshot"));
    }

    @Test
    void authorityOrBrokerOutageDoesNotBlockOtherPath() {
        var calls = new StringBuilder();
        assertThrows(IOException.class, () -> ReconciliationScheduler.both(
                () -> { throw new IOException("指针暂不可读"); }, () -> calls.append("旧").toString()));
        assertThrows(IOException.class, () -> ReconciliationScheduler.both(
                () -> calls.append("新").toString(), () -> { throw new IOException("消息服务断线"); }));
        assertThrows(InterruptedException.class, () -> ReconciliationScheduler.both(
                () -> { throw new InterruptedException(); }, () -> calls.append("不应执行").toString()));
        assertEquals("旧新", calls.toString());
    }

    @Test
    void failureCallbackKeepsOnlyRegisteredErrorCodes() {
        assertEquals(TaskErrorCode.SCHEDULED_FAILED.code(),
                ReconciliationScheduler.safeFailure(new IOException("private upstream details")));
        assertEquals(TaskErrorCode.SCHEDULED_INTERRUPTED.code(),
                ReconciliationScheduler.safeFailure(new InterruptedException("private shutdown details")));
        assertEquals(TaskErrorCode.SEARCH_UNAVAILABLE.code(),
                ReconciliationScheduler.safeFailure(new ValidationException(TaskErrorCode.SEARCH_UNAVAILABLE)));
    }
}
