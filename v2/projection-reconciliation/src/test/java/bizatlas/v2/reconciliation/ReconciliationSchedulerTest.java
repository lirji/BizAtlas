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
        String first = ReconciliationScheduler.dailyRequestId(start);
        assertEquals(first, ReconciliationScheduler.dailyRequestId(start.plusSeconds(899)));
        assertNotEquals(first, ReconciliationScheduler.dailyRequestId(start.plusSeconds(900)));
        assertTrue(ReconciliationScheduler.dailyMode("daily-r81"));
        assertFalse(ReconciliationScheduler.dailyMode(""));
        assertThrows(ValidationException.class, () -> ReconciliationScheduler.dailyMode("custom-snapshot"));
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
