package bizatlas.v2.catalog;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/**
 * 仅在本实例的在线目录 GET 超时或连接失败后暂停读共享缓存。到期后由一个真实冷读探测，
 * 其他请求按原路径回源。状态对象同时标识代次，迟到的请求不能改写新一轮状态。
 */
final class RedisReadBackoff {
    private final long delayNanos;
    private final LongSupplier clock;
    private final AtomicReference<Attempt> state = new AtomicReference<>(new Attempt(Mode.READY, 0));

    RedisReadBackoff(Duration delay, LongSupplier clock) {
        this.delayNanos = delay.toNanos();
        this.clock = clock;
    }

    /** 正常期共用同一代次，不限制并发。返回空表示本次既不读取 Redis 也不回填。 */
    Attempt begin() {
        var current = state.get();
        if (current.mode == Mode.READY) return current;
        if (current.mode == Mode.PROBING || clock.getAsLong() - current.failedAt < delayNanos) return null;
        var probe = new Attempt(Mode.PROBING, 0);
        return state.compareAndSet(current, probe) ? probe : null;
    }

    /** 仅连接失败、超时延长退避，其他结果（含单键异常）恢复正常访问。 */
    void complete(Attempt attempt, boolean readable) {
        if (!readable && delayNanos > 0) {
            state.compareAndSet(attempt, new Attempt(Mode.WAITING, clock.getAsLong()));
        } else if (attempt.mode == Mode.PROBING) {
            state.compareAndSet(attempt, new Attempt(Mode.READY, 0));
        }
    }

    private enum Mode { READY, WAITING, PROBING }
    record Attempt(Mode mode, long failedAt) {}
}
