package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ValidationException;

import java.nio.charset.StandardCharsets;

/** 认证服务分配的主体仅在同一发行者内有意义。标识以原始 UTF-8 字节比较。 */
public record IdentitySubject(String issuer, String value) {
    public IdentitySubject {
        if (!bounded(issuer, 512) || !bounded(value, 255)) {
            throw new ValidationException(KnowledgeErrorCode.INVALID_IDENTITY_SUBJECT);
        }
    }

    private static boolean bounded(String value, int maxBytes) {
        return value != null && !value.isBlank() && value.getBytes(StandardCharsets.UTF_8).length <= maxBytes;
    }
}
