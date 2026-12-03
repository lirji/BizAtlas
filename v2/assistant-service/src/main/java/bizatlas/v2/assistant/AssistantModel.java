package bizatlas.v2.assistant;

import java.net.URI;
import java.net.http.HttpClient;
import java.util.function.Consumer;

import bizatlas.contract.error.ValidationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import tools.jackson.databind.ObjectMapper;

/** 问答只向管理员启用且调用者授权的模型提交最小证据。 */
interface AssistantModel {
    String EXTERNAL_SCOPE = "SCOPE_assistant.model.external";

    LocalIntentModel.Completion structured(String prompt, String input, Object format);

    static boolean mayUseExternal(Jwt caller) {
        return new JwtGrantedAuthoritiesConverter().convert(caller).stream()
                .anyMatch(authority -> authority.getAuthority().equals(EXTERNAL_SCOPE));
    }

    static AssistantModel forAnswer(HttpClient transport, ObjectMapper json, boolean externalAuthorized,
                                    boolean streaming, boolean businessPoints,
                                    Consumer<LocalIntentModel.Usage> recordUsage) throws Exception {
        var provider = System.getenv().getOrDefault("BIZATLAS_V2_ASSISTANT_MODEL_PROVIDER", "ollama");
        return switch (provider) {
            case "ollama" -> localAnswer(transport, json, businessPoints);
            case "deepseek" -> externalAuthorized
                    ? DeepSeekAssistantModel.create(transport, json, streaming, recordUsage) : localAnswer(transport, json, businessPoints);
            default -> throw new ValidationException(ModelErrorCode.PROVIDER_CONFIGURATION_INVALID);
        };
    }

    private static LocalIntentModel localAnswer(HttpClient transport, ObjectMapper json, boolean businessPoints) throws Exception {
        return businessPoints ? LocalIntentModel.forBusinessAnswer(transport, ollamaOrigin(), json) : local(transport, json);
    }

    static LocalIntentModel local(HttpClient client, ObjectMapper json) throws Exception {
        return new LocalIntentModel(client, ollamaOrigin(), json);
    }

    private static URI ollamaOrigin() {
        return ReferenceAssistant.localOrigin("BIZATLAS_V2_AI_OLLAMA_ORIGIN", "http://127.0.0.1:11434");
    }
}
