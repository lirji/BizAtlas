package bizatlas.v2.authority.application;

import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import bizatlas.contract.error.BusinessException;
import bizatlas.draft.DraftContent;
import bizatlas.draft.DraftContentRules;
import bizatlas.v2.authority.application.ReviewIntakeSource.Image;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import bizatlas.v2.authority.domain.ReadingPurpose;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** 以同一次策略修订读取已发布的结构化内容块、许可声明和原图。 */
@Service
public class ReadPublishedMedia {
    private static final String LICENSED = "LICENSED";
    private static final Set<String> REUSE_CODES = Set.of("ORIGINAL", LICENSED);
    private static final int MAX_IMAGES = 8;
    private static final int MAX_PNG_BYTES = 2 * 1024 * 1024;
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
    private final VerifyMembership policy;
    private final PublishedMediaStore store;
    private final ObjectMapper json;

    ReadPublishedMedia(VerifyMembership policy, PublishedMediaStore store, ObjectMapper json) {
        this.policy = policy;
        this.store = store;
        this.json = json;
    }

    /** 返回与精确知识版本绑定的编辑快照。非编辑器知识仍可读，只返回空结构化内容集。 */
    public VerifyMembership.Read<Media> media(IdentitySubject caller, ExactKnowledge exact, ReadingPurpose purpose) {
        return policy.protect(caller, () -> readSnapshot(exact, purpose));
    }

    /** 供已持有知识权威策略快照的详情用例复用，避免正文与媒体读取分属不同修订。 */
    Media readSnapshot(ExactKnowledge exact, ReadingPurpose purpose) {
        return readSnapshot(ExactKnowledge.WORKSPACE, exact, purpose);
    }

    /** 包的导出权已由调用者在同一策略快照核对，读侧继续绑定实际空间和精确审核版。 */
    Media readSnapshot(String workspace, ExactKnowledge exact, ReadingPurpose purpose) {
        var snapshot = store.snapshot(workspace, exact, purpose.channel());
        if (snapshot == null) return null;
        if (snapshot.payload() == null) return new Media(List.of(), List.of());
        Integer assetCount = snapshot.assetCount();
        if (assetCount == null || assetCount > MAX_IMAGES) throw new Unavailable();
        List<DraftContent.Block> blocks;
        try {
            blocks = DraftContentRules.checked(json.readValue(snapshot.payload(), DraftContent.class)).blocks();
        } catch (DraftContentRules.Invalid invalid) {
            throw new Unavailable(invalid);
        }
        if (assetCount == 0) return new Media(blocks, List.of());
        var images = store.images(workspace, exact, purpose.channel()).stream()
                .map(image -> checkedImage(new Image(image.id(), image.caption(), image.alt(), image.reuse(),
                        image.sourceUrl(), image.permissionNote()))).toList();
        if (images.size() != assetCount) throw new Unavailable();
        return new Media(blocks, images);
    }

    /** 无论网页是否已取得素材列表，原图都须重新核对当前授权、撤回及审核集合。 */
    public VerifyMembership.Read<byte[]> image(IdentitySubject caller, ExactKnowledge exact, ReadingPurpose purpose, String asset) {
        return policy.protect(caller, () -> readImage(ExactKnowledge.WORKSPACE, exact, purpose, asset));
    }

    /** 复用当前披露快照，校验同空间冻结元数据和 PNG 原件的组合摘要。 */
    byte[] readImage(String workspace, ExactKnowledge exact, ReadingPurpose purpose, String asset) {
        var image = store.image(workspace, exact, purpose.channel(), asset);
        if (image == null) return null;
        var metadata = checkedImage(new Image(image.id(), image.caption(), image.alt(), image.reuse(),
                image.sourceUrl(), image.permissionNote()));
        byte[] bytes = image.bytes();
        if (bytes == null || bytes.length < PNG_SIGNATURE.length || bytes.length > MAX_PNG_BYTES
                || !Arrays.equals(bytes, 0, PNG_SIGNATURE.length, PNG_SIGNATURE, 0, PNG_SIGNATURE.length)
                || !matchesDigest(image.assetSha(), json.writeValueAsBytes(metadata), bytes)) {
            throw new Unavailable();
        }
        return bytes;
    }

    private static Image checkedImage(Image image) {
        if (!valid(image.caption(), 200) || !valid(image.alt(), 400) || !valid(image.permissionNote(), 400)
                || image.reuse() == null || !REUSE_CODES.contains(image.reuse())
                || (LICENSED.equals(image.reuse()) && image.sourceUrl() == null)) {
            throw new Unavailable();
        }
        try {
            if (!UUID.fromString(image.id()).toString().equals(image.id())) throw new Unavailable();
            if (image.sourceUrl() != null) {
                var uri = URI.create(image.sourceUrl());
                if (!valid(image.sourceUrl(), 512) || !"https".equals(uri.getScheme()) || uri.getHost() == null
                        || uri.getRawUserInfo() != null) throw new Unavailable();
            }
        } catch (IllegalArgumentException invalid) {
            throw new Unavailable(invalid);
        }
        return image;
    }

    private static boolean valid(String text, int limit) {
        return text != null && !text.isBlank() && text.length() <= limit;
    }

    /** 沿用编辑器与审核归档的 SHA-256 格式，将完整许可声明与原图绑定。 */
    private static boolean matchesDigest(byte[] saved, byte[] metadata, byte[] bytes) {
        try {
            var sha = MessageDigest.getInstance("SHA-256");
            sha.update(metadata);
            return MessageDigest.isEqual(saved, sha.digest(bytes));
        } catch (NoSuchAlgorithmException missing) {
            throw new Unavailable(missing);
        }
    }

    /** 浏览器仅读取已冻结、可披露的正文块与许可说明。 */
    public record Media(List<DraftContent.Block> blocks, List<Image> images) {}

    /** 已登记的冻结资源损坏时保留失败语义，不向浏览器交付替代素材。 */
    public static final class Unavailable extends BusinessException {
        private Unavailable() {
            super(PublicationErrorCode.UNAVAILABLE);
        }

        private Unavailable(Throwable cause) {
            super(PublicationErrorCode.UNAVAILABLE, PublicationErrorCode.UNAVAILABLE.message(), cause);
        }
    }
}
