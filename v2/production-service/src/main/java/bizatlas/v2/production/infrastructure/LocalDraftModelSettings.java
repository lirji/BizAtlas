package bizatlas.v2.production.infrastructure;

import java.net.URI;
import java.util.Set;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.production.application.ContentTaskErrorCode;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 本机起草开关及固定目标。打开时要求使用已登记的回环模型服务。 */
@ConfigurationProperties("bizatlas.production.local-draft")
record LocalDraftModelSettings(boolean enabled, URI origin, String model) {
    private static final Set<String> MODELS = Set.of("qwen3:8b", "llama3.1:latest");

    LocalDraftModelSettings {
        if (enabled && (origin == null || !"http".equals(origin.getScheme()) || !"127.0.0.1".equals(origin.getHost())
                || origin.getPort() < 1 || origin.getPort() > 65535 || origin.getRawUserInfo() != null
                || origin.getRawQuery() != null || origin.getRawFragment() != null
                || !(origin.getPath().isEmpty() || "/".equals(origin.getPath())) || model == null || !MODELS.contains(model))) {
            throw new ValidationException(ContentTaskErrorCode.MODEL_CONFIGURATION);
        }
    }
}
