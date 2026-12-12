package bizatlas.v2.assistant;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;

import bizatlas.contract.error.SystemException;
import org.slf4j.LoggerFactory;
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
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(SpringAssistantModel.class);
    static final Duration TIMEOUT = Duration.ofSeconds(18);
    static final int MAX_RESPONSE_CHARS = 8192;
    static final int OUTPUT_TOKEN_LIMIT = 128;
    static final int EXPANDED_OUTPUT_TOKENS = 1000;
    static final int TOOL_OUTPUT_TOKENS = 384;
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
            reply.verifyComplete();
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
            var reply = new Reply().append(response);
            recordUsage.accept(usage(reply));
            var result = response.getResult();
            var calls = result == null ? List.<AssistantMessage.ToolCall>of() : result.getOutput().getToolCalls();
            // 仅写已知结束分类和数量。实际工具名由授权校验之后的用例记录。
            LOG.debug("助手供应商工具回执，供应商 {}，结束类别 {}，返回调用数 {}", provider.wireCode, reply.finish, calls.size());
            reply.verifyComplete();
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
        private Finish finish = Finish.UNREPORTED;
        private boolean overLimit;

        Reply append(ChatResponse response) {
            var result = response.getResult();
            if (result != null) {
                var reported = Finish.read(result.getMetadata().getFinishReason());
                if (reported != Finish.UNREPORTED && finish != Finish.LENGTH && finish != Finish.CONTENT_FILTER) finish = reported;
                String part = result.getOutput().getText();
                if (part != null && !overLimit) {
                    overLimit = part.length() > MAX_RESPONSE_CHARS - text.length();
                    if (!overLimit) text.append(part);
                }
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

        /** 截断结果可能碰巧能解析。保留供应商实际用量，但不披露其中的部分答点或工具。 */
        void verifyComplete() {
            if (overLimit || finish == Finish.LENGTH) throw new SystemException(ModelErrorCode.RESPONSE_LIMIT_EXCEEDED);
            if (finish == Finish.CONTENT_FILTER) throw new SystemException(ModelErrorCode.STRUCTURED_OUTPUT_INVALID);
        }
    }

    private enum Finish {
        STOP, TOOLS, LENGTH, CONTENT_FILTER, UNREPORTED, OTHER;

        private static Finish read(String value) {
            if (value == null || value.isBlank()) return UNREPORTED;
            return switch (value.toLowerCase(Locale.ROOT)) {
                case "stop" -> STOP;
                case "tool_calls", "function_call" -> TOOLS;
                case "length" -> LENGTH;
                case "content_filter" -> CONTENT_FILTER;
                default -> OTHER;
            };
        }
    }
}
