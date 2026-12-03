package bizatlas.assistant;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 统一 V1 模型接入开关、供应方连接和请求预算，沿用运行环境提供的原配置键。
 *
 * @param provider 启用的供应方，默认关闭模型
 * @param allowExternal 部署方是否允许外部供应方。场景仍可要求当前请求明确确认
 * @param timeoutSeconds 单次调用等待上限，单位为秒
 * @param concurrency 同时执行的模型调用上限
 * @param taskEvidenceEnabled 是否允许按业务任务扩展检索证据
 */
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
