package bizatlas.assistant;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** 维持原模型环境变量和配置键，统一绑定供应方、凭据及调用预算。 */
@ConfigurationProperties("bizatlas.ai")
public record AiProperties(
        @DefaultValue("OFF") String provider,
        @DefaultValue("") String baseUrl,
        @DefaultValue("") String model,
        @DefaultValue("") String apiKey,
        @DefaultValue("") String deepseekApiKey,
        boolean allowExternal,
        @DefaultValue("60") int timeoutSeconds,
        @DefaultValue("2") int concurrency,
        @DefaultValue("") String reasoningEffort,
        boolean taskEvidenceEnabled
) {
    /** 配置可能被框架日志引用，只提供类型标识。 */
    @Override
    public String toString() {
        return "AiProperties";
    }
}
