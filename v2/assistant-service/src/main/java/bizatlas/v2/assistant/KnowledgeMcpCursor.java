package bizatlas.v2.assistant;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import bizatlas.contract.error.ValidationException;

/** 续页仅对本机进程的同一工具、选集、精确发行和当前授权修订有效。 */
final class KnowledgeMcpCursor {
    private static final int BODY_BYTES = Integer.BYTES + Long.BYTES;
    private static final long VALID_SECONDS = 300;
    private static final String ALGORITHM = "HmacSHA256";
    private final SecretKeySpec key;

    KnowledgeMcpCursor() {
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        key = new SecretKeySpec(secret, ALGORITHM);
    }

    String encode(int offset, String selection, KnowledgeMcpAuthority.Call call) {
        long expiry = Instant.now().getEpochSecond() + VALID_SECONDS;
        byte[] body = ByteBuffer.allocate(BODY_BYTES).putInt(offset).putLong(expiry).array();
        byte[] tag = sign(body, selection, call);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(ByteBuffer.allocate(body.length + tag.length)
                .put(body).put(tag).array());
    }

    int decode(String cursor, String selection, KnowledgeMcpAuthority.Call call) {
        if (cursor == null) return 0;
        byte[] token;
        try {
            token = Base64.getUrlDecoder().decode(cursor);
        } catch (IllegalArgumentException invalid) {
            throw new bizatlas.contract.error.BusinessException(AssistantErrorCode.MCP_CURSOR_INVALID,
                    AssistantErrorCode.MCP_CURSOR_INVALID.message(), invalid);
        }
        if (token.length != BODY_BYTES + 32) throw new ValidationException(AssistantErrorCode.MCP_CURSOR_INVALID);
        byte[] body = Arrays.copyOf(token, BODY_BYTES);
        var values = ByteBuffer.wrap(body);
        int offset = values.getInt();
        long expiry = values.getLong();
        if (offset < 1 || expiry <= Instant.now().getEpochSecond()
                || !MessageDigest.isEqual(sign(body, selection, call), Arrays.copyOfRange(token, BODY_BYTES, token.length))) {
            throw new ValidationException(AssistantErrorCode.MCP_CURSOR_INVALID);
        }
        return offset;
    }

    private byte[] sign(byte[] body, String selection, KnowledgeMcpAuthority.Call call) {
        try {
            var mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            // 关系的有效期按 UTC 日期计算，翻页不跨有效期边界。
            String binding = call.sequence() + ":" + call.epoch() + ":" + LocalDate.now(ZoneOffset.UTC) + ":" + selection;
            mac.update(binding.getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(body);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
