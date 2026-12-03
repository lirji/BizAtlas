package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ValidationException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.UUID;

/** 作者明确提交已预览的工作修订和精确插图集合。 */
public record ReviewSubmission(String draftId, UUID key, long revision, List<String> assetIds) {
    private static final int MAX_DRAFT_IMAGES = 8;

    public ReviewSubmission {
        if (!canonicalUuid(draftId) || key == null || revision < 1 || assetIds == null || assetIds.size() > MAX_DRAFT_IMAGES
                || assetIds.stream().anyMatch(asset -> !canonicalUuid(asset)) || assetIds.stream().distinct().count() != assetIds.size()) {
            throw new ValidationException(PublicationErrorCode.INVALID_SUBMISSION);
        }
        assetIds = assetIds.stream().sorted().toList();
    }

    /** 命令键和草稿、修订及素材集合一一对应。 */
    public byte[] requestDigest() {
        return digest(draftId + "\n" + revision + "\n" + String.join("\n", assetIds));
    }

    /** 旧版审核表用同样的冻结正文和素材摘要定位同一次送审。 */
    public byte[] snapshotDigest(String payload, String assetJson) {
        return digest(revision + "\n" + payload + "\n" + assetJson);
    }

    private static boolean canonicalUuid(String raw) {
        try {
            return raw != null && UUID.fromString(raw).toString().equals(raw);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("运行环境未提供 SHA-256", missing);
        }
    }
}
