package bizatlas.v2.assistant;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.util.function.Consumer;
import java.util.List;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.tool.ToolCallback;

import bizatlas.contract.error.SystemException;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 只有当前获授外部模型权限的入口才能向配置的供应商提交经过限缩的输入。 */
interface AssistantModel {
    String EXTERNAL_SCOPE = "SCOPE_assistant.model.external";

    Completion structured(String prompt, String input, Object format);

    List<AssistantMessage.ToolCall> tools(String instructions, String input, List<ToolCallback> definitions);

    static boolean mayUseExternal(Jwt caller) {
        return new JwtGrantedAuthoritiesConverter().convert(caller).stream()
                .anyMatch(authority -> authority.getAuthority().equals(EXTERNAL_SCOPE));
    }

    /** 已授权调用者仍须将项目标识、规划修订和复算原始参数留在本地。 */
    static boolean maySendQuestion(Jwt caller, String question) {
        return mayUseExternal(caller) && !ConversationBusinessTools.usesLocalInputs(question);
    }

    static boolean cliExternalEnabled() {
        return Boolean.parseBoolean(System.getenv("BIZATLAS_V2_DEEPSEEK_CLI_EXTERNAL_ENABLED"));
    }

    /** 没有模型授权或凭据时，由业务用例继续交付本地可核验的证据。 */
    static AssistantModel available(HttpClient transport, ObjectMapper json, boolean externalAuthorized,
                                    boolean streaming, boolean expanded, Consumer<Usage> recordUsage) {
        return AssistantModelRouter.deployed().available(transport, json, null, externalAuthorized,
                AssistantModelRouter.Task.REFERENCE_CLASSIFICATION, AssistantModelRouter.Selection.DEEPSEEK,
                streaming, expanded, recordUsage);
    }

    default Verdict classify(String prompt, String input) {
        var completion = structured(prompt, input, "json");
        var value = completion.json();
        if (value.size() != 1 || !value.path("intent").isString()) {
            throw new SystemException(ModelErrorCode.TASK_CLASSIFICATION_MISSING);
        }
        Intent intent;
        try {
            intent = Intent.valueOf(value.path("intent").asString());
        } catch (IllegalArgumentException invalid) {
            throw new SystemException(ModelErrorCode.TASK_CLASSIFICATION_UNKNOWN, null, invalid);
        }
        var usage = completion.usage();
        return new Verdict(intent, usage.provider(), usage.model(), usage.modelDigest(), usage.inputTokens(), usage.outputTokens());
    }

    record Completion(JsonNode json, Usage usage) {}
    record Usage(String provider, String model, String modelDigest, long inputTokens, long outputTokens,
                 @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal estimatedCost,
                 @JsonInclude(JsonInclude.Include.NON_NULL) String currency) {
        Usage(String provider, String model, String modelDigest, long inputTokens, long outputTokens) {
            this(provider, model, modelDigest, inputTokens, outputTokens, null, null);
        }
    }
    enum Intent { KNOWLEDGE_LOOKUP, DESIGN_REFERENCE, OUT_OF_SCOPE }
    record Verdict(Intent intent, String provider, String model, String modelDigest, long inputTokens, long outputTokens) {}
}
