package bizatlas.v2.search;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.contract.error.ValidationException;

/** 签名绑定可读顺序、策略和查询主体。续页无需保留服务端状态，进程重启后旧签名作废。 */
final class PublishedSearchCursor {
    private static final int BODY_SIZE = Integer.BYTES + Long.BYTES;
    private static final int SIGNATURE_SIZE = 32;
    private static final int EXPIRY_SECONDS = 300;
    private static final String HMAC = "HmacSHA256";
    private final SecretKeySpec key;

    PublishedSearchCursor() {
        byte[] secret = new byte[SIGNATURE_SIZE];
        new SecureRandom().nextBytes(secret);
        key = new SecretKeySpec(secret, HMAC);
    }

    String encode(int offset, byte[] binding) throws InfrastructureException {
        byte[] body = ByteBuffer.allocate(BODY_SIZE).putInt(offset)
                .putLong(Instant.now().getEpochSecond() + EXPIRY_SECONDS).array();
        byte[] encoded = ByteBuffer.allocate(BODY_SIZE + SIGNATURE_SIZE).put(body).put(sign(body, binding)).array();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(encoded);
    }

    int decode(String cursor, byte[] binding) throws InfrastructureException {
        if (cursor == null) return 0;
        byte[] encoded = encoded(cursor);
        byte[] body = Arrays.copyOf(encoded, BODY_SIZE);
        var values = ByteBuffer.wrap(body);
        int offset = values.getInt();
        long expiry = values.getLong();
        if (offset < 1 || expiry <= Instant.now().getEpochSecond()
                || !MessageDigest.isEqual(sign(body, binding), Arrays.copyOfRange(encoded, BODY_SIZE, encoded.length))) {
            throw new ValidationException(SearchErrorCode.PAGE_CURSOR_INVALID);
        }
        return offset;
    }

    /** 只作权威回查的窗口提示，披露前还须用最新授权顺序验签。 */
    int offsetHint(String cursor) {
        return cursor == null ? 0 : ByteBuffer.wrap(encoded(cursor)).getInt();
    }

    private static byte[] encoded(String cursor) {
        if (!cursor.matches("[A-Za-z0-9_-]{59}")) throw new ValidationException(SearchErrorCode.PAGE_CURSOR_INVALID);
        byte[] encoded = Base64.getUrlDecoder().decode(cursor);
        if (encoded.length != BODY_SIZE + SIGNATURE_SIZE) throw new ValidationException(SearchErrorCode.PAGE_CURSOR_INVALID);
        return encoded;
    }

    private byte[] sign(byte[] body, byte[] binding) throws InfrastructureException {
        try {
            var mac = Mac.getInstance(HMAC);
            mac.init(key);
            mac.update(binding);
            return mac.doFinal(body);
        } catch (GeneralSecurityException failure) {
            var error = SearchErrorCode.PAGE_SIGNATURE_UNAVAILABLE;
            throw new InfrastructureException(error, error.message(), failure);
        }
    }
}
