package bizatlas.v2.assistant;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import bizatlas.contract.error.SystemException;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.tool.ToolCallback;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 统一聚合供应商用量和结构化结果；原始分片不进入公开回执。 */
final class SpringAssistantModel implements AssistantModel {
    static final Duration TIMEOUT = Duration.ofSeconds(18);
    static final int MAX_RESPONSE_CHARS = 8192;
    static final int OUTPUT_TOKEN_LIMIT = 128;
    static final int EXPANDED_OUTPUT_TOKENS = 1000;
    static final int TOOL_OUTPUT_TOKENS = 384;
    private static final String TOKEN_LIMIT_FINISH_REASON = "length";
    private final ChatModel client;
    private final ObjectMapper json;
    private final AssistantModelRouter.Provider provider;
    private final Billing billing;
    private final String model;
    private final boolean streaming;
    private final Consumer<AssistantModel.Usage> recordUsage;
    private final Function<List<ToolCallback>, ChatOptions> toolOptions;

    SpringAssistantModel(ChatModel client, ObjectMapper json, AssistantModelRouter.Provider provider, Billing billing,
                         String model, boolean streaming, Consumer<AssistantModel.Usage> recordUsage,
                         Function<List<ToolCallback>, ChatOptions> toolOptions) {
        this.client = client;
        this.json = json;
        this.provider = provider;
        this.billing = billing;
        this.model = model;
        this.streaming = streaming;
        this.recordUsage = recordUsage;
        this.toolOptions = toolOptions;
    }

    /** 真实流式响应先聚合再校验，引用最终由调用用例复验。 */
    @Override
    public AssistantModel.Completion structured(String instructions, String input, Object format) {
        try {
            var prompt = new Prompt(List.of(new SystemMessage(instructions), new UserMessage(input)));
            var reply = new Reply();
            if (streaming) {
                client.stream(prompt).reduce(reply, Reply::append).block(TIMEOUT);
            } else {
                reply.append(client.call(prompt));
            }
            var usage = usage(reply);
            // 供应端已回传用量，即使解码或稍后的权威复验失败也应计量。
            recordUsage.accept(usage);
            var value = parseStructuredReply(reply.text.toString());
            if (value == null || !value.isObject()) {
                throw new SystemException(ModelErrorCode.STRUCTURED_OUTPUT_INVALID);
            }
            return new AssistantModel.Completion(value, usage);
        } catch (SystemException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new SystemException(ModelErrorCode.REMOTE_MODEL_UNAVAILABLE, null, failure);
        }
    }

    /** 在供应商响应已完整读取后单独分类 JSON 解码错误，依赖 I/O 失败仍属于供应商不可用。 */
    private JsonNode parseStructuredReply(String raw) {
        try {
            return json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(raw);
        } catch (JacksonException invalid) {
            throw new SystemException(ModelErrorCode.STRUCTURED_OUTPUT_INVALID, null, invalid);
        }
    }

    /** 服务只向供应商登记工具定义，收到的请求仍由调用用例按本地授权和参数检查。 */
    @Override
    public List<AssistantMessage.ToolCall> tools(String instructions, String input, List<ToolCallback> definitions) {
        try {
            var response = client.call(new Prompt(List.of(new SystemMessage(instructions), new UserMessage(input)),
                    toolOptions.apply(definitions)));
            recordUsage.accept(usage(new Reply().append(response)));
            var result = response.getResult();
            // 截断的响应可能带有能解析的部分调用，仍需丢弃整份计划并保留实际用量。
            if (result != null && TOKEN_LIMIT_FINISH_REASON.equalsIgnoreCase(result.getMetadata().getFinishReason())) {
                throw new SystemException(ModelErrorCode.RESPONSE_LIMIT_EXCEEDED);
            }
            var calls = result == null ? List.<AssistantMessage.ToolCall>of() : result.getOutput().getToolCalls();
            if (calls.isEmpty() && provider == AssistantModelRouter.Provider.OPENAI && AssistantReadTools.requiresSelection(definitions)) {
                throw new SystemException(ModelErrorCode.TOOL_PLAN_MISSING);
            }
            return calls;
        } catch (SystemException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new SystemException(ModelErrorCode.REMOTE_MODEL_UNAVAILABLE, null, failure);
        }
    }

    private AssistantModel.Usage usage(Reply reply) {
        return new AssistantModel.Usage(provider.wireCode, model, null, reply.input, reply.output,
                reply.input == 0 || billing == null ? null : billing.estimate(reply.input, reply.output),
                reply.input == 0 || billing == null ? null : "USD");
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
