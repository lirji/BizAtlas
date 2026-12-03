package bizatlas.v2.assistant;

import bizatlas.contract.error.SystemException;

import bizatlas.contract.error.ValidationException;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 只调用已登记且实际安装的本机模型，访问凭据留在目录调用侧。 */
final class LocalIntentModel {
    private static final Set<String> LOCAL_MODELS = Set.of("qwen3:8b", "llama3.1:latest");
    private final ObjectMapper json;
    private final OllamaChatModel client;
    private final String model;
    private final String digest;

    LocalIntentModel(HttpClient transport, URI origin, ObjectMapper json) throws Exception {
        this.json = json;
        model = System.getenv().getOrDefault("BIZATLAS_V2_AI_MODEL", "qwen3:8b");
        if (!LOCAL_MODELS.contains(model)) {
            throw new ValidationException(ModelErrorCode.MODEL_NOT_ALLOWED);
        }
        digest = installedDigest(transport, origin);
        var factory = new JdkClientHttpRequestFactory(transport);
        factory.setReadTimeout(Duration.ofSeconds(40));
        var api = OllamaApi.builder().baseUrl(origin.toString())
                .restClientBuilder(RestClient.builder().requestFactory(factory)).build();
        var singletonAttempt = new RetryTemplate(RetryPolicy.builder().maxRetries(0).build());
        client = OllamaChatModel.builder().ollamaApi(api).options(options("json")).retryTemplate(singletonAttempt).build();
    }

    private String installedDigest(HttpClient transport, URI origin) throws Exception {
        var request = HttpRequest.newBuilder(origin.resolve("/api/tags")).timeout(Duration.ofSeconds(3)).GET().build();
        var response = transport.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            if (response.statusCode() != 200) {
                throw new SystemException(ModelErrorCode.MODEL_REGISTRY_UNAVAILABLE);
            }
            for (var description : json.readTree(ReferenceAssistant.boundedUtf8(body, 32 * 1024)).path("models")) {
                if (model.equals(description.path("name").asString())) {
                    String sha = description.path("digest").asString();
                    if (sha.matches("[0-9a-f]{64}")) {
                        return sha;
                    }
                }
            }
        }
        throw new SystemException(ModelErrorCode.MODEL_NOT_INSTALLED);
    }

    /** 仅接受模型给出的任务分类，来源与事实字段不允许由模型写入。 */
    Verdict classify(String prompt, String input) {
        Completion completion = structured(prompt, input, "json");
        var value = completion.json();
        if (value.size() != 1 || !value.path("intent").isString()) {
            throw new SystemException(ModelErrorCode.TASK_CLASSIFICATION_MISSING);
        }
        Intent intent;
        try {
            intent = Intent.valueOf(value.path("intent").asString());
        } catch (IllegalArgumentException invalid) {
            throw new SystemException(ModelErrorCode.TASK_CLASSIFICATION_UNKNOWN);
        }
        var usage = completion.usage();
        return new Verdict(intent, usage.provider(), usage.model(), usage.modelDigest(), usage.inputTokens(), usage.outputTokens());
    }

    /** 回传受限 JSON 和实际用量，具体契约由调用用例核对。 */
    Completion structured(String prompt, String input, Object format) {
        var result = client.call(new Prompt(List.of(new SystemMessage(prompt), new UserMessage(input)), options(format)));
        var value = json.readTree(result.getResult().getOutput().getText());
        if (value == null || !value.isObject()) {
            throw new SystemException(ModelErrorCode.STRUCTURED_OUTPUT_INVALID);
        }
        var usage = result.getMetadata().getUsage();
        return new Completion(value, new Usage("ollama", model, digest, usage.getPromptTokens().longValue(),
                usage.getCompletionTokens().longValue()));
    }

    private OllamaChatOptions options(Object format) {
        // 单次 Schema 覆盖仍沿用已核对的模型和容量，避免引入供应端默认模型。
        return OllamaChatOptions.builder().model(model).temperature(0.0).disableThinking()
                .format(format).numCtx(2048).numPredict(48).keepAlive("0").build();
    }

    record Completion(JsonNode json, Usage usage) {}
    record Usage(String provider, String model, String modelDigest, long inputTokens, long outputTokens) {}
    enum Intent { KNOWLEDGE_LOOKUP, DESIGN_REFERENCE, OUT_OF_SCOPE }
    record Verdict(Intent intent, String provider, String model, String modelDigest, long inputTokens, long outputTokens) {}
}
