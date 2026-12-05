package bizatlas.v2.authority;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import bizatlas.v2.contracts.GovernanceWorker;
import org.junit.jupiter.api.Test;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证常驻消费者重建依赖连接、后续继续处理，关闭时有机会退出进行中的回合。 */
class GovernanceWorkerTest {
    @Test
    void restartsAfterFailureAndStopsBeforeTakingNewWork() throws InterruptedException {
        var attempts = new AtomicInteger();
        var failures = new AtomicInteger();
        var recovered = new CountDownLatch(1);
        var stopped = new CountDownLatch(1);
        var failure = new AtomicReference<Thread>();
        try (var worker = new GovernanceWorker("test", failures::incrementAndGet, running -> {
            if (attempts.incrementAndGet() == 1) {
                failure.set(Thread.currentThread());
                throw new IOException();
            }
            if (Thread.currentThread() == failure.get()) recovered.countDown();
            while (running.getAsBoolean()) Thread.sleep(10);
            stopped.countDown();
        })) {
            worker.start();
            assertTrue(recovered.await(5, SECONDS));
            assertEquals(1, failures.get());
        }
        assertTrue(stopped.await(1, SECONDS));
        assertEquals(2, attempts.get());
    }
}
