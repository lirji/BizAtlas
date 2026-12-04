package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ValidationException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/** 将已批准的精确送审快照纳入下一份探索清单。 */
public record ReviewRelease(long reviewId, UUID key, String reason, String module) {
    public ReviewRelease {
        reason = reason == null ? "" : reason.strip();
        if (reviewId < 1 || key == null || reason.isEmpty() || reason.length() > 1_000
                || module != null && (module.length() > 191 || !module.matches("module\\.[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+"))) {
            throw new ValidationException(PublicationErrorCode.INVALID_RELEASE);
        }
    }

    /** 同一出箱去重空间按动作及业务内容识别重放。 */
    public byte[] requestDigest() {
        try {
            String input = "RELEASE\n" + reviewId + "\n" + reason;
            if (module != null) input = "RELEASE_MODULE\n" + reviewId + "\n" + module + "\n" + reason;
            return MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("运行环境未提供 SHA-256", missing);
        }
    }
}
