package bizatlas.assistant;


import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import com.fasterxml.jackson.annotation.JsonValue;
import bizatlas.contract.error.ErrorCode;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static bizatlas.common.Rows.row;

/** 服务端模型适配器，浏览器只可选择知识范围，模型地址和密钥由运行配置固定。 */
@Component
public class AssistantModel {
    private static final int MAX_RESPONSE_BYTES = 262_144;
    private static final Logger LOG = LoggerFactory.getLogger(AssistantModel.class);
    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]", "::1");
    private static final URI DEEPSEEK_ENDPOINT = URI.create("https://api.deepseek.com");
    private static final String CHAT = "/chat/completions";
    private static final int MAX_OUTPUT_TOKENS = 2_400;

    enum Provider {
        OFF("OFF"), DEEPSEEK("DEEPSEEK"), OPENAI_COMPATIBLE("OPENAI_COMPATIBLE");
        final String code;
        Provider(String code) { this.code = code; }
    }
    public enum Availability {
        CONFIGURED("CONFIGURED"), DISABLED("DISABLED"), INVALID_CONFIGURATION("INVALID_CONFIGURATION"), EXTERNAL_DISABLED("EXTERNAL_DISABLED");
        private final String code;
        Availability(String code) { this.code = code; }
        @JsonValue public String code() { return code; }
    }
    /** 模型降级原因同时用于助手和生产任务，使用原响应编码。 */
    public enum Issue implements ErrorCode {
        MODEL_UNAVAILABLE("MODEL_UNAVAILABLE", "模型暂不可用"), MODEL_BUSY("MODEL_BUSY", "模型并发额度已用完"),
        MODEL_TIMEOUT("MODEL_TIMEOUT", "模型调用已超时"), INVALID_MODEL_RESPONSE("INVALID_MODEL_RESPONSE", "模型回执无效");

        private final String code;
        private final String message;

        Issue(String code, String message) {
            this.code = code;
            this.message = message;
        }

        @Override public String code() { return code; }
        @Override public String message() { return message; }
        @Override public FailureCategory category() { return FailureCategory.DEPENDENCY; }
    }
    public record Status(Availability availability, String provider, String model, boolean external) {}
    record Usage(long inputTokens, long outputTokens) {}
    record Answer(String output, Usage usage) {}

    /** 模型故障一直使用原降级分支，内部保留网络和解析原因。 */
    public static final class Failure extends RuntimeException {
        final Issue issue;
        Failure(Issue issue) { this(issue, null); }
        Failure(Issue issue, Throwable cause) {
            super(issue.message(), cause);
            this.issue = issue;
        }
        public Issue issue() { return issue; }
    }

    private final Semaphore slots;
    private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(4)).build();
    private final ScheduledThreadPoolExecutor deadlines = new ScheduledThreadPoolExecutor(1,
            task -> Thread.ofPlatform().daemon().name("bizatlas-model-deadline").unstarted(task));
    private final ObjectMapper json;
    private final URI base;
    private final String apiKey;
    private final Duration timeout;
    private final String localReasoningEffort;
    private final Status status;

    AssistantModel(ObjectMapper json, AiProperties properties) {
        this.json = json;
        deadlines.setRemoveOnCancelPolicy(true);
        this.slots = new Semaphore(Math.clamp(properties.concurrency(), 1, 8), true);
        this.timeout = Duration.ofSeconds(Math.clamp(properties.timeoutSeconds(), 3, 90));
        Provider provider = null;
        URI uri;
        try {
            String configured = properties.provider().strip();
            provider = java.util.Arrays.stream(Provider.values()).filter(value -> value.code.equals(configured))
                    .findFirst().orElseThrow(IllegalArgumentException::new);
            uri = provider == Provider.DEEPSEEK ? DEEPSEEK_ENDPOINT : URI.create(properties.baseUrl().strip());
        } catch (IllegalArgumentException invalid) {
            // 保留提供方诊断状态，避免记录可能包含凭据的原始地址。
            uri = null;
        }
        this.base = uri;
        this.apiKey = (provider == Provider.DEEPSEEK ? properties.deepseekApiKey() : properties.apiKey()).strip();
        boolean validHost = uri != null && uri.getHost() != null;
        boolean external = validHost && !LOOPBACK.contains(uri.getHost().toLowerCase(Locale.ROOT));
        this.localReasoningEffort = external ? "" : properties.reasoningEffort().strip();
        boolean valid = validHost && uri.getUserInfo() == null && uri.getRawQuery() == null && uri.getFragment() == null
                && ("https".equals(uri.getScheme()) || !external && "http".equals(uri.getScheme()))
                && properties.model().matches("[a-zA-Z0-9][a-zA-Z0-9._:/-]{0,119}");
        Availability availability;
        if (provider == Provider.OFF) availability = Availability.DISABLED;
        else if (provider == null || !valid) availability = Availability.INVALID_CONFIGURATION;
        else if (provider == Provider.DEEPSEEK && this.apiKey.isBlank()) availability = Availability.DISABLED;
        else if (external && !properties.allowExternal()) availability = Availability.EXTERNAL_DISABLED;
        else availability = Availability.CONFIGURED;
        this.status = new Status(availability, provider == null ? Provider.OFF.code : provider.code,
                availability == Availability.CONFIGURED ? properties.model() : "", external);
    }

    public Status status() { return status; }

    /** 模型检查核对真实配置与发现列表，不携带用户问题或知识。 */
    boolean probe() {
        JsonNode output = call("/models", null);
        for (JsonNode model : output.path("data")) {
            if (status.model().equals(model.path("id").asText())) return true;
        }
        return false;
    }

    /** 调用端完成权限与外传许可决策后才进入适配器。 */
    Answer generate(String instructions, String questionAndContext) {
        JsonNode output = call(CHAT, generationRequest(instructions, questionAndContext, false));
        JsonNode choice = output.path("choices").path(0);
        String content = choice.path("message").path("content").asText("");
        if (!"stop".equals(choice.path("finish_reason").asText()) || content.isBlank()) {
            throw new Failure(Issue.INVALID_MODEL_RESPONSE);
        }
        return new Answer(content, usage(output));
    }

    /** 按指定字段起草。结果通过编辑器完整性检查后才允许入库。 */
    public JsonNode generateDraft(String context, List<String> fields) {
        var example = new java.util.TreeMap<String, String>();
        for (String field : fields) example.put(field, "level".equals(field) ? "L2" : "字段内容");
        var shape = row("summary", "业务价值", "scope", "适用条件与待核验项", "fields", example);
        try {
            return json.readTree(generate(PromptTemplates.DRAFT + json.writeValueAsString(shape), context).output());
        } catch (tools.jackson.core.JacksonException invalid) {
            throw new Failure(Issue.INVALID_MODEL_RESPONSE);
        }
    }

    private Map<String, Object> generationRequest(String instructions, String context, boolean stream) {
        var messages = List.of(row("role", "system", "content", instructions),
                row("role", "user", "content", context));
        var request = row("model", status.model(), "messages", messages, "stream", stream,
                "response_format", row("type", "json_object"));
        if (Provider.DEEPSEEK.code.equals(status.provider())) {
            request.put("max_tokens", MAX_OUTPUT_TOKENS);
            request.put("thinking", row("type", "disabled"));
        } else {
            request.put("max_completion_tokens", MAX_OUTPUT_TOKENS);
            if (!localReasoningEffort.isEmpty()) request.put("reasoning_effort", localReasoningEffort);
        }
        if (stream) request.put("stream_options", row("include_usage", true));
        return request;
    }

    /** 读取 SSE 协议的可见正文。总时限涵盖等候响应头与停顿中的正文。 */
    Answer stream(String instructions, String context, Consumer<String> fragments) {
        if (status.availability() != Availability.CONFIGURED) throw new Failure(Issue.MODEL_UNAVAILABLE);
        if (!slots.tryAcquire()) throw new Failure(Issue.MODEL_BUSY);
        long deadline = System.nanoTime() + timeout.toNanos();
        var timedOut = new AtomicBoolean();
        try {
            var payload = generationRequest(instructions, context, true);
            var response = client.send(request(CHAT, "text/event-stream", payload).build(), HttpResponse.BodyHandlers.ofInputStream());
            try (var body = response.body()) {
                if (response.statusCode() != 200) throw new Failure(Issue.MODEL_UNAVAILABLE);
                var stop = deadlines.schedule(() -> {
                    timedOut.set(true);
                    try {
                        body.close();
                    } catch (IOException ignored) {
                        LOG.debug("模型超时清理时正文流已关闭或无法继续读取");
                    }
                }, Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                try {
                    return readStream(new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8)), fragments);
                } catch (IOException | Failure failed) {
                    if (Thread.currentThread().isInterrupted()) throw new CancellationException();
                    if (timedOut.get()) throw new Failure(Issue.MODEL_TIMEOUT);
                    throw failed;
                } finally {
                    stop.cancel(false);
                }
            }
        } catch (java.net.http.HttpTimeoutException exhausted) {
            throw new Failure(Issue.MODEL_TIMEOUT, exhausted);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CancellationException();
        } catch (IOException | IllegalArgumentException unavailable) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            throw new Failure(Issue.MODEL_UNAVAILABLE, unavailable);
        } catch (tools.jackson.core.JacksonException invalid) {
            throw new Failure(Issue.INVALID_MODEL_RESPONSE, invalid);
        } finally {
            slots.release();
        }
    }

    private Answer readStream(BufferedReader input, Consumer<String> fragments) throws IOException {
        var output = new StringBuilder();
        var line = new StringBuilder();
        var event = new StringBuilder();
        var usage = new Usage(-1, -1);
        boolean finished = false;
        int count = 0;
        int next;
        while ((next = input.read()) != -1) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            if (++count > MAX_RESPONSE_BYTES) throw new Failure(Issue.INVALID_MODEL_RESPONSE);
            if (next != '\n') {
                line.append((char) next);
                continue;
            }
            String value = line.toString();
            line.setLength(0);
            if (value.endsWith("\r")) value = value.substring(0, value.length() - 1);
            if (value.startsWith("data:")) {
                if (!event.isEmpty()) event.append('\n');
                event.append(value.substring(5).stripLeading());
                continue;
            }
            if (!value.isEmpty() || event.isEmpty()) continue;
            String data = event.toString();
            event.setLength(0);
            if ("[DONE]".equals(data)) {
                if (!finished || output.toString().isBlank()) break;
                return new Answer(output.toString(), usage);
            }
            var chunk = json.readTree(data);
            if (chunk.has("error")) throw new Failure(Issue.MODEL_UNAVAILABLE);
            if (chunk.path("usage").isObject()) usage = usage(chunk);
            var choice = chunk.path("choices").path(0);
            String text = choice.path("delta").path("content").asText("");
            if (!text.isEmpty()) {
                if (finished) throw new Failure(Issue.INVALID_MODEL_RESPONSE);
                output.append(text);
                fragments.accept(text);
            }
            String reason = choice.path("finish_reason").asText("");
            if (!reason.isEmpty()) {
                if (!"stop".equals(reason)) throw new Failure(Issue.INVALID_MODEL_RESPONSE);
                finished = true;
            }
        }
        throw new Failure(Issue.INVALID_MODEL_RESPONSE);
    }

    private Usage usage(JsonNode response) {
        var tokens = response.path("usage");
        return new Usage(tokens.path("prompt_tokens").asLong(-1), tokens.path("completion_tokens").asLong(-1));
    }

    @PreDestroy void close() { deadlines.shutdownNow(); }

    private HttpRequest.Builder request(String path, String accept, Map<String, Object> payload) {
        var uri = URI.create(base.toString().replaceFirst("/+$", "") + path);
        var request = HttpRequest.newBuilder(uri).timeout(timeout).header("Accept", accept);
        if (!apiKey.isBlank()) request.header("Authorization", "Bearer " + apiKey);
        if (payload != null) request.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)));
        return request;
    }

    private JsonNode call(String path, Map<String, Object> payload) {
        if (status.availability() != Availability.CONFIGURED) throw new Failure(Issue.MODEL_UNAVAILABLE);
        if (!slots.tryAcquire()) throw new Failure(Issue.MODEL_BUSY);
        try {
            var request = request(path, "application/json", payload);
            var pending = client.sendAsync(request.build(), ignored -> new LimitedBody());
            try {
                var response = pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
                if (response.statusCode() != 200) throw new Failure(Issue.MODEL_UNAVAILABLE);
                return json.readTree(response.body());
            } catch (TimeoutException timeoutExceeded) {
                pending.cancel(true);
                throw new Failure(Issue.MODEL_TIMEOUT, timeoutExceeded);
            } catch (InterruptedException interrupted) {
                pending.cancel(true);
                Thread.currentThread().interrupt();
                throw new Failure(Issue.MODEL_UNAVAILABLE, interrupted);
            } catch (ExecutionException failure) {
                throw new Failure(Issue.MODEL_UNAVAILABLE, failure.getCause());
            } catch (tools.jackson.core.JacksonException invalid) {
                throw new Failure(Issue.INVALID_MODEL_RESPONSE, invalid);
            }
        } catch (IllegalArgumentException invalidRequest) {
            throw new Failure(Issue.MODEL_UNAVAILABLE, invalidRequest);
        } finally {
            slots.release();
        }
    }

    /** 限制上游响应正文，避免兼容接口异常输出占用无界内存。 */
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> body = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long bytes;
        private boolean rejected;

        @Override public CompletionStage<byte[]> getBody() { return body.getBody(); }
        @Override public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            body.onSubscribe(subscription);
        }
        @Override public void onNext(List<ByteBuffer> next) {
            bytes += next.stream().mapToLong(ByteBuffer::remaining).sum();
            if (bytes > MAX_RESPONSE_BYTES) {
                rejected = true;
                subscription.cancel();
                body.onError(new IOException());
                return;
            }
            body.onNext(next);
        }
        @Override public void onError(Throwable error) { if (!rejected) body.onError(error); }
        @Override public void onComplete() { if (!rejected) body.onComplete(); }
    }
}
