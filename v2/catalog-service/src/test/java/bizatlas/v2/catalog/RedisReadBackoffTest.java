package bizatlas.v2.catalog;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class RedisReadBackoffTest {
    private final AtomicLong clock = new AtomicLong(Long.MAX_VALUE - 50);
    private final RedisReadBackoff gate = new RedisReadBackoff(Duration.ofNanos(100), clock::get);

    @Test
    void oneProbePerWindowAndLateCompletionsCannotOverwriteRecovery() throws Exception {
        var late = gate.begin();
        gate.complete(gate.begin(), false);
        gate.complete(late, true);
        clock.addAndGet(99);
        assertNull(gate.begin());
        clock.incrementAndGet();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var attempts = IntStream.range(0, 32).mapToObj(i -> pool.submit(() -> {
                start.await();
                return gate.begin();
            })).toList();
            start.countDown();
            var probes = attempts.stream().map(RedisReadBackoffTest::resolve).filter(Objects::nonNull).toList();
            assertEquals(1, probes.size());
            clock.addAndGet(200);
            assertNull(gate.begin());
            gate.complete(probes.getFirst(), false);
        }
        clock.addAndGet(99);
        assertNull(gate.begin());
        clock.incrementAndGet();
        gate.complete(gate.begin(), true);
        gate.complete(late, false);
        assertNotNull(gate.begin());
        assertNotNull(gate.begin());
    }

    private static RedisReadBackoff.Attempt resolve(Future<RedisReadBackoff.Attempt> result) {
        try {
            return result.get();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void zeroKeepsOriginalReadThroughBehavior() {
        var disabled = new RedisReadBackoff(Duration.ZERO, clock::get);
        disabled.complete(disabled.begin(), false);
        assertNotNull(disabled.begin());
    }
}
