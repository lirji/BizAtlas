package bizatlas.v2.production.infrastructure;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import bizatlas.contract.error.ValidationException;
import bizatlas.contract.error.InfrastructureException;
import bizatlas.v2.production.ProductionErrorCode;
import bizatlas.v2.production.application.DraftBaseLookup;
import bizatlas.v2.production.application.DraftCaller;
import bizatlas.v2.production.application.DraftReadStore.Base;
import bizatlas.v2.production.application.DraftSaves.Reason;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** 按一个有界批次转发原调用者票据。禁止重定向或把票据转送到请求决定的目的地址。 */
@Component
class AuthorityDraftBaseClient implements DraftBaseLookup {
    private static final String ROUTE = "/api/v2/knowledge/reference/governance/draft-bases/verify";
    private static final int RESPONSE_BUDGET = 64 * 1024;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(4);
    private static final Receipt UNAVAILABLE = new Receipt(Decision.UNAVAILABLE, Map.of());
    private static final Receipt FORBIDDEN = new Receipt(Decision.FORBIDDEN, Map.of());
    private final URI endpoint;
    private final HttpClient client;
    private final ObjectMapper json;

    AuthorityDraftBaseClient(@Value("${bizatlas.production.authority-origin:}") String configured, ObjectMapper json) {
        endpoint = configured.isBlank() ? null : loopback(configured).resolve(ROUTE);
        client = endpoint == null ? null : HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        this.json = json;
    }

    @Override
    public Receipt verify(DraftCaller caller, Set<Base> candidates) {
        if (candidates.isEmpty()) return new Receipt(Decision.CHECKED, Map.of());
        if (endpoint == null) return UNAVAILABLE;
        if (caller.token() == null || caller.token().isBlank()) return FORBIDDEN;
        try {
            var request = HttpRequest.newBuilder(endpoint).timeout(REQUEST_TIMEOUT)
                    .header("Authorization", "Bearer " + caller.token()).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(new Input(candidates)))).build();
            var pending = client.sendAsync(request, info -> info.statusCode() == 200 ? new BoundedBody()
                    : HttpResponse.BodySubscribers.replacing(new byte[0]));
            try {
                var reply = pending.get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
                if (reply.statusCode() == 401 || reply.statusCode() == 403) return FORBIDDEN;
                if (reply.statusCode() != 200) return UNAVAILABLE;
                return checked(json.readValue(reply.body(), Output.class), candidates);
            } finally {
                if (!pending.isDone()) pending.cancel(true);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return UNAVAILABLE;
        } catch (ExecutionException | TimeoutException | JacksonException failure) {
            return UNAVAILABLE;
        }
    }

    /** 完整读取纳入外层截止时间。超限取消网络订阅，避免分块响应绕开声明长度。 */
    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> buffered = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long transferred;

        @Override public CompletionStage<byte[]> getBody() { return buffered.getBody(); }

        @Override public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            buffered.onSubscribe(value);
        }

        @Override public void onNext(List<ByteBuffer> buffers) {
            for (var buffer : buffers) transferred += buffer.remaining();
            if (transferred > RESPONSE_BUDGET) {
                subscription.cancel();
                buffered.onError(new InfrastructureException(Reason.UNAVAILABLE));
                return;
            }
            buffered.onNext(buffers);
        }

        @Override public void onError(Throwable failure) { buffered.onError(failure); }
        @Override public void onComplete() { buffered.onComplete(); }
    }

    /** 回执必须完整限制于本次精确候选，防止串用另一批次的发行或接口结果。 */
    private static Receipt checked(Output output, Set<Base> candidates) {
        if (output == null || output.allowed() == null || output.allowed().size() > candidates.size()) return UNAVAILABLE;
        Map<Base, String> allowed = new HashMap<>();
        for (var item : output.allowed()) {
            if (item == null || item.type() == null || item.type().isBlank()) return UNAVAILABLE;
            var base = new Base(item.id(), item.version(), item.release());
            if (!candidates.contains(base) || allowed.putIfAbsent(base, item.type()) != null) return UNAVAILABLE;
        }
        return new Receipt(Decision.CHECKED, Map.copyOf(allowed));
    }

    /** Production 向 Authority 转发原凭证时共用固定回环地址校验。 */
    static URI loopback(String value) {
        try {
            URI uri = URI.create(value);
            if ("http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost()) && uri.getPort() > 0 && uri.getPort() <= 65_535
                    && uri.getRawUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && (uri.getPath().isEmpty() || "/".equals(uri.getPath()))) {
                return uri;
            }
        } catch (IllegalArgumentException invalid) {
            var failure = new ValidationException(ProductionErrorCode.AUTHORITY_ENDPOINT_INVALID);
            failure.initCause(invalid);
            throw failure;
        }
        throw new ValidationException(ProductionErrorCode.AUTHORITY_ENDPOINT_INVALID);
    }

    record Input(Set<Base> references) {}
    record Output(List<Allowed> allowed) {}
    record Allowed(String id, long version, long release, String type) {}
}
