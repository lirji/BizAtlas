package bizatlas.v2.assistant;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import bizatlas.contract.error.SystemException;
import bizatlas.contract.error.ValidationException;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.springframework.ai.deepseek.api.ResponseFormat;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.client.reactive.JdkClientHttpConnector;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

/** 外部模型适配器只产生待复核的结构化结果，模型分片不会进入公开响应。 */
final class DeepSeekAssistantModel implements AssistantModel {
    private static final URI ORIGIN = URI.create("https://api.deepseek.com");
    private static final Duration TIMEOUT = Duration.ofSeconds(18);
    private static final int MAX_RESPONSE_CHARS = 8192;
    private static final int OUTPUT_TOKEN_LIMIT = 128;
    private static final Set<String> MODELS = Set.of("deepseek-flash", "deepseek-v4-flash", "deepseek-v4-pro", "deepseek-chat");
    private final ChatModel client;
    private final ObjectMapper json;
    private final Billing billing;
    private final String model;
    private final boolean streaming;
    private final Consumer<LocalIntentModel.Usage> recordUsage;

    DeepSeekAssistantModel(ChatModel client, ObjectMapper json, Billing billing, String model, boolean streaming,
                           Consumer<LocalIntentModel.Usage> recordUsage) {
        this.client = client;
        this.json = json;
        this.billing = billing;
        this.model = model;
        this.streaming = streaming;
        this.recordUsage = recordUsage;
    }

    static DeepSeekAssistantModel create(HttpClient client, ObjectMapper json, boolean streaming,
                                         Consumer<LocalIntentModel.Usage> recordUsage) {
        String key = System.getenv("DEEPSEEK_API_KEY");
        String model = System.getenv().getOrDefault("BIZATLAS_V2_DEEPSEEK_MODEL", "deepseek-flash");
        if (key == null || key.isBlank() || !MODELS.contains(model)) {
            throw new ValidationException(ModelErrorCode.PROVIDER_CONFIGURATION_INVALID);
        }
        return new DeepSeekAssistantModel(build(client, ORIGIN, key, model), json,
                new Billing(rate("BIZATLAS_V2_DEEPSEEK_INPUT_PER_MILLION"),
                        rate("BIZATLAS_V2_DEEPSEEK_OUTPUT_PER_MILLION")), model, streaming, recordUsage);
    }

    /** 沿用共享 HTTP 连接预算，禁重试以免重复计费。 */
    static ChatModel build(HttpClient client, URI origin, String key, String model) {
        var requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(TIMEOUT);
        var api = DeepSeekApi.builder().baseUrl(origin.toString()).apiKey(key)
                .restClientBuilder(RestClient.builder().requestFactory(requestFactory))
                .webClientBuilder(WebClient.builder().clientConnector(new JdkClientHttpConnector(client))
                        .codecs(config -> config.defaultCodecs().maxInMemorySize(MAX_RESPONSE_CHARS * 4)))
                .build();
        var options = DeepSeekChatOptions.builder().model(model).disableThinking().temperature(0.0)
                .maxTokens(OUTPUT_TOKEN_LIMIT).responseFormat(ResponseFormat.builder().type(ResponseFormat.Type.JSON_OBJECT).build())
                .build();
        return DeepSeekChatModel.builder().deepSeekApi(api).options(options)
                .retryTemplate(new RetryTemplate(RetryPolicy.builder().maxRetries(0).build())).build();
    }

    /** 真实流式响应先聚合再校验，引用最终由调用用例复验。 */
    @Override
    public LocalIntentModel.Completion structured(String instructions, String input, Object format) {
        try {
            var prompt = new Prompt(List.of(new SystemMessage(instructions), new UserMessage(input)));
            var reply = new Reply();
            if (streaming) {
                client.stream(prompt).reduce(reply, Reply::append).block(TIMEOUT);
            } else {
                reply.append(client.call(prompt));
            }
            var usage = new LocalIntentModel.Usage("deepseek", model, null, reply.input, reply.output,
                    billing.estimate(reply.input, reply.output), "USD");
            // 供应端已回传用量，即使解码或稍后的权威复验失败也应计量。
            recordUsage.accept(usage);
            var value = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(reply.text.toString());
            if (value == null || !value.isObject()) {
                throw new SystemException(ModelErrorCode.STRUCTURED_OUTPUT_INVALID);
            }
            return new LocalIntentModel.Completion(value, usage);
        } catch (SystemException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new SystemException(ModelErrorCode.REMOTE_MODEL_UNAVAILABLE, null, failure);
        }
    }

    private static BigDecimal rate(String key) {
        String raw = System.getenv(key);
        if (raw == null || !raw.matches("[0-9]{1,5}(\\.[0-9]{1,6})?")) {
            throw new ValidationException(ModelErrorCode.PROVIDER_CONFIGURATION_INVALID);
        }
        return new BigDecimal(raw);
    }

    /** 以获准部署的统一费率估算，供应商的折扣和账单独立核对。 */
    record Billing(BigDecimal inputPerMillion, BigDecimal outputPerMillion) {
        BigDecimal estimate(long input, long output) {
            return inputPerMillion.multiply(BigDecimal.valueOf(input))
                    .add(outputPerMillion.multiply(BigDecimal.valueOf(output))).movePointLeft(6);
        }
    }

    private static final class Reply {
        private final StringBuilder text = new StringBuilder();
        private int input;
        private int output;

        Reply append(ChatResponse response) {
            var result = response.getResult();
            if (result != null && result.getOutput().getText() != null) {
                String part = result.getOutput().getText();
                if (part.length() > MAX_RESPONSE_CHARS - text.length()) {
                    throw new SystemException(ModelErrorCode.RESPONSE_LIMIT_EXCEEDED);
                }
                text.append(part);
            }
            var usage = response.getMetadata().getUsage();
            if (usage != null) {
                if (usage.getPromptTokens() != null) {
                    input = Math.max(input, usage.getPromptTokens());
                }
                if (usage.getCompletionTokens() != null) {
                    output = Math.max(output, usage.getCompletionTokens());
                }
            }
            return this;
        }
    }
}
