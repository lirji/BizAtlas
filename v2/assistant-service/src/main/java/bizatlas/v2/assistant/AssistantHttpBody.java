package bizatlas.v2.assistant;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import bizatlas.contract.error.InfrastructureException;

/** 为精确取证及身份复验限制完整响应，避免半截正文持续占用任务或事务资源。 */
public final class AssistantHttpBody {
    private static final byte[] EMPTY = new byte[0];

    private AssistantHttpBody() {}

    /** 调用者已有的请求时限同时约束响应头和正文；超时与中断均取消底层读取。 */
    public static Receipt read(HttpClient client, HttpRequest request, int limit)
            throws IOException, InterruptedException {
        long deadline = System.nanoTime() + request.timeout().orElseThrow().toNanos();
        var receipt = new CompletableFuture<Receipt>();
        var pending = client.sendAsync(request, response -> {
            if (response.statusCode() == 200) return new BoundedBody(limit);
            // 依赖拒绝已由状态码确定，错误正文不能延迟权限判断或作为业务证据。
            receipt.complete(new Receipt(response.statusCode(), EMPTY));
            return HttpResponse.BodySubscribers.replacing(EMPTY);
        });
        pending.whenComplete((response, failure) -> {
            if (failure != null) receipt.completeExceptionally(failure);
            else receipt.complete(new Receipt(response.statusCode(), response.body()));
        });
        try {
            return receipt.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException timedOut) {
            var failure = new HttpTimeoutException(AssistantErrorCode.UPSTREAM_RECEIPT_INCOMPLETE.message());
            failure.initCause(timedOut);
            throw failure;
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof IOException io) throw io;
            throw incomplete(failed.getCause());
        } finally {
            if (!pending.isDone()) pending.cancel(true);
        }
    }

    /** 成功回执返回有界正文，拒绝或错误回执只保留 HTTP 状态。 */
    public record Receipt(int statusCode, byte[] body) {}

    private static InfrastructureException incomplete(Throwable cause) {
        return new InfrastructureException(AssistantErrorCode.UPSTREAM_RECEIPT_INCOMPLETE,
                AssistantErrorCode.UPSTREAM_RECEIPT_INCOMPLETE.message(), cause);
    }

    /** 允许原有工具入口区分超长正文和传输中断，保留各自的错误契约。 */
    static final class BodyTooLarge extends InfrastructureException {
        private BodyTooLarge() {
            super(AssistantErrorCode.UPSTREAM_RECEIPT_INCOMPLETE);
        }
    }

    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> buffer = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private int remaining;

        private BoundedBody(int limit) {
            remaining = limit;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return buffer.getBody();
        }

        @Override
        public void onSubscribe(Flow.Subscription upstream) {
            subscription = upstream;
            buffer.onSubscribe(upstream);
        }

        @Override
        public void onNext(List<ByteBuffer> chunks) {
            for (var chunk : chunks) {
                remaining -= chunk.remaining();
                if (remaining < 0) {
                    subscription.cancel();
                    buffer.onError(new BodyTooLarge());
                    return;
                }
            }
            buffer.onNext(chunks);
        }

        @Override
        public void onError(Throwable failure) {
            buffer.onError(failure);
        }

        @Override
        public void onComplete() {
            buffer.onComplete();
        }
    }
}
