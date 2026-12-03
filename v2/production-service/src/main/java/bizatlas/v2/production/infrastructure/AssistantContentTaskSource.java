package bizatlas.v2.production.infrastructure;

import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.production.application.ContentTaskAssistantSource;
import bizatlas.v2.production.application.ContentTaskErrorCode;
import bizatlas.v2.production.application.DraftCaller;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Production 仅向服务端配置的回环地址转发原凭证，读取单个有界来源。 */
@Component
class AssistantContentTaskSource implements ContentTaskAssistantSource {
    private static final String SESSIONS = "/api/v2/assistant/reference/sessions/";
    private static final Duration TIMEOUT = Duration.ofSeconds(6);
    private static final int MAX_BYTES = 12 * 1024;
    private static final long MAX_SEQUENCE = 0xffff_ffffL;
    private static final int MAX_TEXT = 1200;
    private static final Pattern DIGEST = Pattern.compile("[a-f0-9]{64}");
    private final URI assistant;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .proxy(ProxySelector.of(null)).followRedirects(HttpClient.Redirect.NEVER).build();

    AssistantContentTaskSource(@Value("${bizatlas.production.assistant-origin:}") String origin, ObjectMapper json) {
        this.json = json;
        try {
            assistant = origin.isBlank() ? null : AuthorityDraftBaseClient.loopback(origin);
        } catch (ValidationException invalid) {
            throw new BusinessException(ContentTaskErrorCode.SOURCE_CONFIGURATION, ContentTaskErrorCode.SOURCE_CONFIGURATION.message(), invalid);
        }
    }

    @Override
    public Proof verify(DraftCaller caller, Pointer pointer) {
        if (assistant == null) throw fail(ContentTaskErrorCode.SOURCE_UNAVAILABLE);
        if (caller.token() == null || caller.token().isBlank()) throw fail(ContentTaskErrorCode.FORBIDDEN);
        var endpoint = assistant.resolve(SESSIONS + pointer.session() + "/turns/" + pointer.turn()
                + "/production-gap?finding=" + pointer.finding());
        var request = HttpRequest.newBuilder(endpoint).timeout(TIMEOUT).header("Authorization", "Bearer " + caller.token()).GET().build();
        var pending = http.sendAsync(request, info -> info.statusCode() == 200 ? new BoundedSource()
                : HttpResponse.BodySubscribers.replacing(new byte[0]));
        try {
            var reply = pending.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            return switch (reply.statusCode()) {
                case 200 -> validate(pointer, json.readTree(reply.body()));
                case 401, 403 -> throw fail(ContentTaskErrorCode.FORBIDDEN);
                case 404 -> throw fail(ContentTaskErrorCode.SOURCE_MISSING);
                case 409 -> throw fail(ContentTaskErrorCode.SOURCE_CHANGED);
                default -> throw fail(ContentTaskErrorCode.SOURCE_UNAVAILABLE);
            };
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw cause(interrupted);
        } catch (ExecutionException | TimeoutException | JacksonException unavailable) {
            throw cause(unavailable);
        } finally {
            if (!pending.isDone()) pending.cancel(true);
        }
    }

    private static Proof validate(Pointer pointer, JsonNode value) {
        if (value == null || !value.isObject()) throw fail(ContentTaskErrorCode.SOURCE_UNAVAILABLE);
        String session = value.path("session").asText();
        String turn = value.path("turn").asText();
        int finding = value.path("finding").asInt(-1);
        if (!pointer.equals(new Pointer(session, turn, finding))) throw fail(ContentTaskErrorCode.SOURCE_UNAVAILABLE);
        String format = value.path("format").asText();
        String kind = value.path("kind").asText();
        String digest = value.path("receiptDigest").asText();
        String text = value.path("text").asText();
        long sequence = value.path("sequence").asLong();
        long epoch = value.path("policyEpoch").asLong();
        boolean supported = switch (format) {
            case "V1" -> "GAP".equals(kind) || finding == 0 && "NO_MATCH".equals(kind);
            case "V2" -> finding == 0 && "INSUFFICIENT_EVIDENCE".equals(kind);
            default -> false;
        };
        if (!supported || sequence < 1 || sequence > MAX_SEQUENCE || epoch < 1 || !DIGEST.matcher(digest).matches()
                || text.isBlank() || text.length() > MAX_TEXT) throw fail(ContentTaskErrorCode.SOURCE_UNAVAILABLE);
        return new Proof(new Origin(session, turn, finding, format, kind, sequence, digest), epoch, text);
    }

    private static BusinessException fail(ContentTaskErrorCode reason) { return new BusinessException(reason); }

    private static BusinessException cause(Exception failure) {
        return new BusinessException(ContentTaskErrorCode.SOURCE_UNAVAILABLE, ContentTaskErrorCode.SOURCE_UNAVAILABLE.message(), failure);
    }

    /** 限制已授权单条回执的累计字节，不依赖对方声明长度。 */
    private static final class BoundedSource implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> bytes = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long seen;

        @Override public CompletionStage<byte[]> getBody() { return bytes.getBody(); }
        @Override public void onSubscribe(Flow.Subscription value) { subscription = value; bytes.onSubscribe(value); }
        @Override public void onNext(List<ByteBuffer> chunks) {
            seen += chunks.stream().mapToLong(ByteBuffer::remaining).sum();
            if (seen > MAX_BYTES) {
                subscription.cancel();
                bytes.onError(fail(ContentTaskErrorCode.SOURCE_UNAVAILABLE));
            } else {
                bytes.onNext(chunks);
            }
        }
        @Override public void onError(Throwable failure) { bytes.onError(failure); }
        @Override public void onComplete() { bytes.onComplete(); }
    }
}
