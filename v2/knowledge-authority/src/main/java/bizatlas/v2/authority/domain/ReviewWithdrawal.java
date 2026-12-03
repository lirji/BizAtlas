package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ValidationException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/** 撤回以审核单和精确命令键表意，理由进入治理记录。 */
public record ReviewWithdrawal(long reviewId, UUID key, String reason) {
    public ReviewWithdrawal {
        reason = reason == null ? "" : reason.strip();
        if (reviewId < 1 || key == null || reason.isEmpty() || reason.length() > 1_000) {
            throw new ValidationException(PublicationErrorCode.INVALID_WITHDRAWAL);
        }
    }

    /** 同一命令键仅接受相同审核目标和理由。 */
    public byte[] requestDigest() {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest((reviewId + "\n" + reason).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("运行环境未提供 SHA-256", missing);
        }
    }

    public enum ReviewState {
        RELEASED("RELEASED"), WITHDRAWN("WITHDRAWN");

        public final String code;

        ReviewState(String code) {
            this.code = code;
        }
    }
}
