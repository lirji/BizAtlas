package bizatlas.v2.authority.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/** 将已批准的精确送审快照纳入下一份探索清单。 */
public record ReviewRelease(long reviewId, UUID key, String reason) {
    public ReviewRelease {
        reason = reason == null ? "" : reason.strip();
        if (reviewId < 1 || key == null || reason.isEmpty() || reason.length() > 1_000) {
            throw new IllegalArgumentException("发布需要审核单、命令键及有效理由");
        }
    }

    /** 同一出箱去重空间按动作及业务内容识别重放。 */
    public byte[] requestDigest() {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(("RELEASE\n" + reviewId + "\n" + reason).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("运行环境未提供 SHA-256", missing);
        }
    }
}
