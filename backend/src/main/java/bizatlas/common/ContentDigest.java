package bizatlas.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** 种子回执、导入指纹与快照统一使用 UTF-8 的 SHA-256。 */
public final class ContentDigest {
    private ContentDigest() {}

    /** 保持已存储摘要的输入编码和字节格式。 */
    public static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
