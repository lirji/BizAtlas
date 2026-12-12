package bizatlas.v2.assistant;

import java.net.URI;
import java.net.http.HttpClient;
import java.util.List;
import java.util.function.Consumer;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.springframework.ai.deepseek.api.ResponseFormat;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.client.reactive.JdkClientHttpConnector;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.databind.ObjectMapper;

/** DeepSeek 使用 Spring AI 原生适配器，外发批准、用量和工具授权由统一模型入口处理。 */
final class DeepSeekAssistantModel {
    static final URI ORIGIN = URI.create("https://api.deepseek.com");

    private DeepSeekAssistantModel() {}

    static SpringAssistantModel create(HttpClient client, ObjectMapper json, URI origin, String key, String model,
                                       boolean streaming, int outputTokens, SpringAssistantModel.Billing billing,
                                       Consumer<AssistantModel.Usage> recordUsage) {
        return new SpringAssistantModel(build(client, origin, key, model, outputTokens), json,
                AssistantModelRouter.Provider.DEEPSEEK, billing, model, streaming, recordUsage,
                definitions -> tools(definitions, outputTokens));
    }

    static DeepSeekChatOptions tools(List<ToolCallback> definitions, int outputTokens) {
        return DeepSeekChatOptions.builder().disableThinking().maxTokens(outputTokens)
                .responseFormat(ResponseFormat.builder().type(ResponseFormat.Type.TEXT).build()).toolCallbacks(definitions).build();
    }

    /** 沿用共享 HTTP 连接预算，禁重试以免重复计费。 */
    static ChatModel build(HttpClient client, URI origin, String key, String model) {
        return build(client, origin, key, model, SpringAssistantModel.OUTPUT_TOKEN_LIMIT);
    }

    static ChatModel build(HttpClient client, URI origin, String key, String model, int outputTokens) {
        var requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(SpringAssistantModel.TIMEOUT);
        var api = DeepSeekApi.builder().baseUrl(origin.toString()).apiKey(key)
                .restClientBuilder(RestClient.builder().requestFactory(requestFactory))
                .webClientBuilder(WebClient.builder().clientConnector(new JdkClientHttpConnector(client))
                        .codecs(config -> config.defaultCodecs().maxInMemorySize(SpringAssistantModel.MAX_RESPONSE_CHARS * 4)))
                .build();
        var options = DeepSeekChatOptions.builder().model(model).disableThinking().temperature(0.0)
                .maxTokens(outputTokens).responseFormat(ResponseFormat.builder().type(ResponseFormat.Type.JSON_OBJECT).build())
                .build();
        return DeepSeekChatModel.builder().deepSeekApi(api).options(options)
                .retryTemplate(new RetryTemplate(RetryPolicy.builder().maxRetries(0).build())).build();
    }

}
