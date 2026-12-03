package bizatlas.v2.resources;

import bizatlas.contract.error.ValidationException;

import bizatlas.contract.error.InfrastructureException;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

/** 只接受本切片允许的 PNG，按实际字节计算摘要用于幂等与回读验证。 */
record ReferenceImage(String digest, byte[] bytes) {
    private static final byte[] SIGNATURE = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
    static final int MAX_BYTES = 8 * 1024 * 1024;

    static ReferenceImage read(InputStream source) throws IOException {
        var content = source.readNBytes(MAX_BYTES + 1);
        if (content.length > MAX_BYTES || content.length < SIGNATURE.length
                || !Arrays.equals(content, 0, SIGNATURE.length, SIGNATURE, 0, SIGNATURE.length)) {
            throw new InfrastructureException(ResourceErrorCode.PNG_REJECTED);
        }
        return new ReferenceImage(sha256(content), content);
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("运行环境需要 SHA-256", unavailable);
        }
    }

    /** 回读必须二次核对摘要，索引或对象可读不代表内容仍完整。 */
    static ReferenceImage checked(InputStream content, String expected) throws IOException {
        var image = read(content);
        if (!image.digest().equals(expected)) {
            throw new InfrastructureException(ResourceErrorCode.CONTENT_DIGEST_MISMATCH);
        }
        return image;
    }

    static String pathKey(String digest) {
        if (!digest.matches("[a-f0-9]{64}")) {
            throw new ValidationException(ResourceErrorCode.ASSET_KEY_INVALID);
        }
        return digest + ".png";
    }
}
