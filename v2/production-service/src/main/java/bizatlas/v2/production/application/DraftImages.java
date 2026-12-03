package bizatlas.v2.production.application;

import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

import bizatlas.draft.DraftPng;
import bizatlas.v2.production.application.DraftReadStore.Image;
import bizatlas.v2.production.application.DraftSaves.Reason;
import bizatlas.v2.production.application.DraftSaves.Rejected;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** 将带许可记录的 PNG 关联到作者自己的工作稿，审核仍会冻结它实际提交的素材集合。 */
@Service
@ConditionalOnProperty(name = "bizatlas.production.draft-write-enabled", havingValue = "true")
public class DraftImages {
    private static final int MAX_DRAFT_IMAGES = 8;
    private final DraftReads queries;
    private final DraftReadStore reads;
    private final DraftSaveStore writes;
    private final DraftSaves transactions;
    private final ObjectMapper json;

    DraftImages(DraftReads queries, DraftReadStore reads, DraftSaveStore writes, DraftSaves transactions, ObjectMapper json) {
        this.queries = queries;
        this.reads = reads;
        this.writes = writes;
        this.transactions = transactions;
        this.json = json;
    }

    /** 先核对草稿可见性，再在事务外解码。替换只改变当前草稿关联，旧素材不会被覆盖。 */
    public Image attach(String issuer, String subject, String workspace, String id, long revision, Image metadata,
                        String replaces, byte[] bytes) {
        var allowed = queries.detail(issuer, subject, workspace, id);
        switch (allowed.decision()) {
            case FORBIDDEN -> throw new Rejected(Reason.FORBIDDEN);
            case MISSING -> throw new Rejected(Reason.MISSING);
            case UNAVAILABLE -> throw new Rejected(Reason.UNAVAILABLE);
            case FOUND -> { }
        }
        Image image = checked(metadata);
        if (image.id().equals(replaces)) throw new Rejected(Reason.IMAGE_INVALID);
        byte[] png;
        try {
            png = DraftPng.normalize(bytes);
        } catch (DraftPng.Invalid invalid) {
            throw new Rejected(Reason.IMAGE_INVALID, invalid);
        }
        byte[] hash = digest(image, png);
        return transactions.withWriter(issuer, subject, workspace, scope -> {
            var draft = reads.draft(scope, id);
            if (draft == null) throw new Rejected(Reason.MISSING);
            var replaced = replaces == null ? null : writes.imageState(scope, id, replaces);
            if (replaces != null && replaced == null) throw new Rejected(Reason.MISSING);
            var previous = writes.imageState(scope, id, image.id());
            if (previous != null) {
                // 幂等重试必须对应当前素材及同一个替换关系，已退役的素材标识不能重新激活。
                if (previous.supersededBy() != null || !MessageDigest.isEqual(hash, previous.digest())
                        || replaced != null && !image.id().equals(replaced.supersededBy())) {
                    throw new Rejected(Reason.CONFLICT);
                }
                return image;
            }
            // 工作稿图片可独立上传，送审仍需提交当前修订以及实际预览的整组图片标识。
            if (draft.revision() != revision || replaced != null && replaced.supersededBy() != null) {
                throw new Rejected(Reason.CONFLICT);
            }
            if (replaced == null && reads.images(scope, id).size() >= MAX_DRAFT_IMAGES) throw new Rejected(Reason.IMAGE_COUNT);
            DraftSaves.requireOne(writes.addImage(scope, id, image, hash, png));
            // 新素材和旧关联一起提交，重用现有策略锁避免读取到中间状态。
            if (replaced != null) DraftSaves.requireOne(writes.supersedeImage(scope, id, replaces, image.id()));
            DraftSaves.requireOne(writes.auditImage(scope, id, image.id(), replaces));
            return image;
        });
    }

    private static Image checked(Image image) {
        var reuse = Arrays.stream(Reuse.values()).filter(item -> item.code.equals(image.reuse())).findFirst()
                .orElseThrow(() -> new Rejected(Reason.IMAGE_INVALID));
        String source = image.sourceUrl() == null || image.sourceUrl().isBlank() ? null : image.sourceUrl().strip();
        if (reuse == Reuse.LICENSED && source == null) throw new Rejected(Reason.IMAGE_INVALID);
        if (source != null) {
            try {
                var uri = URI.create(text(source, 512));
                if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) {
                    throw new Rejected(Reason.IMAGE_INVALID);
                }
            } catch (IllegalArgumentException invalid) {
                throw new Rejected(Reason.IMAGE_INVALID, invalid);
            }
        }
        return new Image(image.id(), text(image.caption(), 200), text(image.alt(), 400), reuse.code,
                source, text(image.permissionNote(), 400));
    }

    private static String text(String value, int limit) {
        if (value == null || value.isBlank() || value.strip().length() > limit) throw new Rejected(Reason.IMAGE_INVALID);
        return value.strip();
    }

    private byte[] digest(Image image, byte[] png) {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            hash.update(json.writeValueAsBytes(image));
            return hash.digest(png);
        } catch (NoSuchAlgorithmException impossible) {
            throw new Rejected(Reason.UNAVAILABLE, impossible);
        }
    }

    /** 持久化许可编码沿用作者工作区的合同。 */
    private enum Reuse {
        ORIGINAL("ORIGINAL"), LICENSED("LICENSED");
        private final String code;
        Reuse(String code) { this.code = code; }
    }
}
