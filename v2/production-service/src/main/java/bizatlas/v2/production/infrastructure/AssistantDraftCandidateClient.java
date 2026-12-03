package bizatlas.v2.production.infrastructure;

import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.production.application.ContentTaskErrorCode;
import bizatlas.v2.production.application.DraftCandidateGenerator;
import bizatlas.v2.production.application.DraftCaller;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 生产服务仅向内部助手提交已获准的材料，模型供应商及其凭证归助手服务管理。 */
@Component
@EnableConfigurationProperties(RemoteDraftSettings.class)
class AssistantDraftCandidateClient implements DraftCandidateGenerator {
    private static final String ENDPOINT = "/api/v2/assistant/production/draft-candidates";
    private static final int MAX_RESPONSE_BYTES = 32 * 1024;
    private static final int MAX_MODEL_LENGTH = 120;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration MODEL_TIMEOUT = Duration.ofSeconds(38);
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
    private static final Set<String> TOP_FIELDS = Set.of("summary", "scope", "fields", "model", "digest");
    private final Semaphore available = new Semaphore(1);
    private final URI assistant;
    private final ObjectMapper json;
    private final HttpClient http;

    AssistantDraftCandidateClient(RemoteDraftSettings settings, ObjectMapper json) {
        this.json = json;
        try {
            assistant = settings.remoteDraftEnabled()
                    ? AuthorityDraftBaseClient.loopback(Objects.requireNonNullElse(settings.assistantOrigin(), "")).resolve(ENDPOINT)
                    : null;
        } catch (ValidationException invalid) {
            throw fail(ContentTaskErrorCode.MODEL_CONFIGURATION, invalid);
        }
        http = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).proxy(ProxySelector.of(null))
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override
    public boolean enabled() {
        return assistant != null;
    }

    @Override
    public Candidate generate(DraftCaller caller, Request input) {
        if (!enabled()) throw fail(ContentTaskErrorCode.MODEL_DISABLED);
        if (!caller.externalDraftAuthorized() || caller.token() == null || caller.token().isBlank()) {
            throw fail(ContentTaskErrorCode.FORBIDDEN);
        }
        if (!input.externalMaterialAllowed()) throw fail(ContentTaskErrorCode.MATERIAL_PERMISSION);
        if (!available.tryAcquire()) throw fail(ContentTaskErrorCode.MODEL_CAPACITY);
        try {
            var request = HttpRequest.newBuilder(assistant).timeout(MODEL_TIMEOUT)
                    .header("Authorization", "Bearer " + caller.token())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(input))).build();
            var result = json.reader().with(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(exchange(request));
            return candidate(result, input.fields());
        } catch (JacksonException invalid) {
            throw fail(ContentTaskErrorCode.MODEL_OUTPUT, invalid);
        } finally {
            available.release();
        }
    }

    private static Candidate candidate(JsonNode value, List<String> keys) {
        if (value == null || !value.isObject()) throw fail(ContentTaskErrorCode.MODEL_OUTPUT);
        var fields = value.path("fields");
        String model = value.path("model").asText("");
        String digest = value.path("digest").asText("");
        if (!TOP_FIELDS.equals(Set.copyOf(value.propertyNames())) || !value.path("summary").isTextual()
                || !value.path("scope").isTextual() || !fields.isObject() || !Set.copyOf(keys).equals(Set.copyOf(fields.propertyNames()))
                || fields.valueStream().anyMatch(field -> !field.isTextual()) || !value.path("model").isTextual()
                || model.isBlank() || model.length() > MAX_MODEL_LENGTH || !value.path("digest").isTextual()
                || !DIGEST.matcher(digest).matches()) {
            throw fail(ContentTaskErrorCode.MODEL_OUTPUT);
        }
        var content = new LinkedHashMap<String, String>();
        fields.properties().forEach(entry -> content.put(entry.getKey(), entry.getValue().asText()));
        return new Candidate(value.path("summary").asText(), value.path("scope").asText(), Map.copyOf(content), model, digest);
    }

    private byte[] exchange(HttpRequest request) {
        var pending = http.sendAsync(request, info -> info.statusCode() == HttpStatus.OK.value() ? new BoundedReply()
                : HttpResponse.BodySubscribers.replacing(new byte[0]));
        try {
            var reply = pending.get(MODEL_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            return switch (HttpStatus.resolve(reply.statusCode())) {
                case OK -> reply.body();
                case UNAUTHORIZED, FORBIDDEN -> throw fail(ContentTaskErrorCode.FORBIDDEN);
                case TOO_MANY_REQUESTS -> throw fail(ContentTaskErrorCode.MODEL_CAPACITY);
                case null, default -> throw fail(ContentTaskErrorCode.MODEL_UNAVAILABLE);
            };
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw fail(ContentTaskErrorCode.MODEL_UNAVAILABLE, interrupted);
        } catch (ExecutionException unavailable) {
            if (unavailable.getCause() instanceof BusinessException business) throw business;
            throw fail(ContentTaskErrorCode.MODEL_UNAVAILABLE, unavailable);
        } catch (TimeoutException unavailable) {
            throw fail(ContentTaskErrorCode.MODEL_UNAVAILABLE, unavailable);
        } finally {
            if (!pending.isDone()) pending.cancel(true);
        }
    }

    private static BusinessException fail(ContentTaskErrorCode reason) { return new BusinessException(reason); }

    private static BusinessException fail(ContentTaskErrorCode reason, Throwable cause) {
        return new BusinessException(reason, reason.message(), cause);
    }

    /** HTTP 分块也按累计字节中止，并由外层等待涵盖整个响应读取。 */
    private static final class BoundedReply implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> body = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long size;

        @Override public CompletionStage<byte[]> getBody() { return body.getBody(); }

        @Override public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            body.onSubscribe(value);
        }

        @Override public void onNext(List<ByteBuffer> buffers) {
            size += buffers.stream().mapToLong(ByteBuffer::remaining).sum();
            if (size > MAX_RESPONSE_BYTES) {
                subscription.cancel();
                body.onError(fail(ContentTaskErrorCode.MODEL_OUTPUT));
            } else {
                body.onNext(buffers);
            }
        }

        @Override public void onError(Throwable failure) { body.onError(failure); }
        @Override public void onComplete() { body.onComplete(); }
    }

}
