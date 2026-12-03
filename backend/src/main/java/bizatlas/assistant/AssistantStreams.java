package bizatlas.assistant;

import java.io.IOException;
import java.util.concurrent.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import bizatlas.common.ApiError;

/** 有界流式编排。显式停止和心跳失败都会取消工作任务。 */
@Component
class AssistantStreams {
    private static final long STREAM_TIMEOUT_MILLIS = 95_000;
    private static final Logger LOG = LoggerFactory.getLogger(AssistantStreams.class);
    private final ConcurrentMap<String, Stream> active = new ConcurrentHashMap<>();
    private final ExecutorService workers = new ThreadPoolExecutor(0, 8, 30, TimeUnit.SECONDS, new SynchronousQueue<>(),
            runnable -> Thread.ofPlatform().daemon().name("bizatlas-ai-stream").unstarted(runnable));
    private final ScheduledExecutorService clock = Executors.newSingleThreadScheduledExecutor(
            runnable -> Thread.ofPlatform().daemon().name("bizatlas-ai-heartbeat").unstarted(runnable));

    AssistantStreams() {
        clock.scheduleWithFixedDelay(() -> active.forEach((key, stream) -> {
            try {
                stream.emitter().send(SseEmitter.event().comment("keepalive"));
            } catch (IOException | IllegalStateException closed) {
                stop(key, stream);
            }
        }), 2, 2, TimeUnit.SECONDS);
    }

    private record Stream(String login, SseEmitter emitter, FutureTask<Void> task) {}

    /** 先登记取消句柄，再提交生成，避免请求断开时漏掉仍在排队的任务。 */
    SseEmitter begin(String login, String id, Consumer<BiConsumer<String, Object>> work) {
        var emitter = new SseEmitter(STREAM_TIMEOUT_MILLIS);
        var task = new FutureTask<Void>(() -> {
            try {
                send(emitter, "started", java.util.Map.of("stream", id));
                work.accept((event, value) -> send(emitter, event, value));
            } catch (ApiError.Problem problem) {
                send(emitter, "error", java.util.Map.of("code", problem.code(), "message", problem.getMessage()));
            } catch (CancellationException cancelled) {
                // 上游已关闭，执行 finally 清理且保留客户端的停止状态。
                return null;
            } catch (RuntimeException unexpected) {
                LOG.warn("后台生成失败，类型 {}", unexpected.getClass().getSimpleName());
                var error = AssistantErrorCode.STREAM_FAILED;
                send(emitter, "error", java.util.Map.of("code", error.code(), "message", error.message()));
            } finally {
                active.computeIfPresent(id, (key, current) -> current.emitter() == emitter ? null : current);
                emitter.complete();
            }
            return null;
        });
        var stream = new Stream(login, emitter, task);
        if (active.putIfAbsent(id, stream) != null) throw ApiError.changed();
        emitter.onCompletion(() -> stop(id, stream));
        emitter.onTimeout(() -> stop(id, stream));
        emitter.onError(error -> stop(id, stream));
        try {
            workers.execute(task);
        } catch (RejectedExecutionException full) {
            active.remove(id, stream);
            throw ApiError.unavailable();
        }
        return emitter;
    }

    void stop(String login, String id) {
        var stream = active.get(id);
        if (stream != null && stream.login().equals(login)) stop(id, stream);
    }

    private void stop(String id, Stream stream) {
        if (!active.remove(id, stream)) return;
        stream.task().cancel(true);
        stream.emitter().complete();
    }

    private void send(SseEmitter emitter, String event, Object data) {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
        try {
            emitter.send(SseEmitter.event().name(event).data(data));
        } catch (IOException | IllegalStateException closed) {
            throw new CancellationException();
        }
    }

    @PreDestroy void close() {
        active.forEach(this::stop);
        clock.shutdownNow();
        workers.shutdownNow();
    }
}
