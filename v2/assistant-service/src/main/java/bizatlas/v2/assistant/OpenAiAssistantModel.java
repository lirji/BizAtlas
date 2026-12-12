package bizatlas.v2.assistant;

import java.net.URI;
import java.util.List;
import java.util.function.Consumer;

import com.openai.client.OpenAIClientAsyncImpl;
import com.openai.client.OpenAIClientImpl;
import com.openai.core.ClientOptions;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.tool.ToolCallback;
import tools.jackson.databind.ObjectMapper;

/** 使用已登记的账户模型。结构化结果仍须通过业务校验，工具定义交给模型选择而由业务服务执行。 */
final class OpenAiAssistantModel {
    static final URI ORIGIN = URI.create("https://api.openai.com/v1");

    private OpenAiAssistantModel() {}

    static ChatModel build(URI origin, String key, String model, int outputTokens) {
        var options = OpenAiChatOptions.builder().baseUrl(origin.toString()).apiKey(key).model(model)
                .timeout(SpringAssistantModel.TIMEOUT).maxRetries(0).maxCompletionTokens(outputTokens).store(false)
                .streamUsage(true).responseFormat(format(OpenAiChatModel.ResponseFormat.Type.JSON_OBJECT)).build();
        var client = ClientOptions.builder().baseUrl(origin.toString()).apiKey(key).maxRetries(0)
                .timeout(SpringAssistantModel.TIMEOUT).httpClient(new OpenAiApprovedTransport(origin)).build();
        return OpenAiChatModel.builder().options(options).openAiClient(new OpenAIClientImpl(client))
                .openAiClientAsync(new OpenAIClientAsyncImpl(client)).build();
    }

    static SpringAssistantModel create(ChatModel chat, ObjectMapper json, String model, boolean streaming, int outputTokens,
                                       SpringAssistantModel.Billing billing, Consumer<AssistantModel.Usage> recordUsage) {
        return new SpringAssistantModel(chat, json, AssistantModelRouter.Provider.OPENAI, billing, model, streaming,
                recordUsage, definitions -> tools(definitions, outputTokens));
    }

    private static OpenAiChatOptions tools(List<ToolCallback> definitions, int outputTokens) {
        var options = OpenAiChatOptions.builder().maxCompletionTokens(outputTokens)
                .responseFormat(format(OpenAiChatModel.ResponseFormat.Type.TEXT)).parallelToolCalls(true).toolCallbacks(definitions);
        if (AssistantReadTools.requiresSelection(definitions)) options.toolChoice("required");
        return options.build();
    }

    private static OpenAiChatModel.ResponseFormat format(OpenAiChatModel.ResponseFormat.Type type) {
        return OpenAiChatModel.ResponseFormat.builder().type(type).build();
    }
}
