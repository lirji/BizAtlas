package bizatlas.v2.contracts;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.contract.error.SystemException;
import bizatlas.contract.error.ValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 在业务 JVM 内独立排队。依赖失败后关闭当前连接，等待后从最后的持久化位置续办。 */
public final class GovernanceWorker implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(GovernanceWorker.class);
    private static final Duration MAX_RETRY_DELAY = Duration.ofSeconds(30);
    private static final long SHUTDOWN_SECONDS = 8;

    private final ExecutorService executor;
    private final String role;
    private final Runnable recordFailure;
    private final Work work;
    private volatile boolean running;

    public GovernanceWorker(String role, Runnable recordFailure, Work work) {
        this.role = role;
        this.recordFailure = recordFailure;
        this.work = work;
        executor = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon(true).name("governance-" + role).factory());
    }

    /** 每个工作职责仅有一个本机线程，不占用在线请求和定时任务的执行池。 */
    public void start() {
        running = true;
        executor.execute(this::follow);
    }

    private void follow() {
        var delay = Duration.ofSeconds(1);
        while (running) {
            long start = System.nanoTime();
            try {
                work.run(() -> running);
                return;
            } catch (InterruptedException stopping) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception failure) {
                recordFailure.run();
                if (System.nanoTime() - start >= MAX_RETRY_DELAY.toNanos()) {
                    delay = Duration.ofSeconds(1);
                }
                LOGGER.warn("治理后台处理待重试 · 职责={} · 错误={} · 等待秒数={}", role, code(failure), delay.toSeconds());
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException stopping) {
                    Thread.currentThread().interrupt();
                    return;
                }
                delay = Duration.ofSeconds(Math.min(MAX_RETRY_DELAY.toSeconds(), delay.toSeconds() * 2));
            }
        }
    }

    private static String code(Exception failure) {
        return switch (failure) {
            case InfrastructureException e -> e.error().code();
            case SystemException e -> e.error().code();
            case ValidationException e -> e.error().code();
            default -> failure.getClass().getSimpleName();
        };
    }

    /** 停止获取新工作，尚未持久确认的消息由 Broker 或租约交给下一次运行。 */
    @Override
    public void close() {
        if (!running) return;
        running = false;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(SHUTDOWN_SECONDS, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException stopping) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /** 每轮维护应在停止信号到达后退出，失败由外部重建客户端并重试。 */
    @FunctionalInterface
    public interface Work {
        void run(BooleanSupplier running) throws Exception;
    }
}
