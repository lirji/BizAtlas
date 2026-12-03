package bizatlas.publication;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import bizatlas.common.ApiError;
import bizatlas.draft.DraftContent;
import bizatlas.draft.DraftContentRules;
import bizatlas.identity.PolicyFence;
import bizatlas.knowledge.AtlasRead;

import static bizatlas.common.RequestIds.requireResourceUuid;
import static bizatlas.knowledge.AtlasRead.*;
import static bizatlas.publication.EditorMapper.*;

/** 保存审核前工作态。正式知识版本由后续送审动作生成，避免与种子版本互相占号。 */
@Service
class DraftEditor {
    private static final int MAX_PNG_BYTES = 2 * 1024 * 1024;
    private static final int MAX_IMAGE_EDGE = 4096;
    private static final int MAX_DRAFT_IMAGES = 8;

    record Base(String id, long version, long release) {}
    record Save(long revision, Base base, DraftContent content) {}
    /** 图片接口仅披露元数据，原图和摘要由单独的持久化读取负责。 */
    record Image(String id, String caption, String alt, String reuse, String sourceUrl, String permissionNote) {
        static Image from(ImageRow row) {
            return new Image(row.id(), row.caption(), row.alt(), row.reuse(), row.sourceUrl(), row.permissionNote());
        }
    }
    record Draft(String id, long revision, Base base, DraftContent content, List<Image> images) {}
    record Listing(String workspace, List<Draft> items) {}
    enum Reuse {
        ORIGINAL("ORIGINAL"), LICENSED("LICENSED");
        final String code;
        Reuse(String code) { this.code = code; }
    }

    private final EditorMapper store;
    private final AtlasRead atlas;
    private final PolicyFence policy;
    private final ObjectMapper json;

    DraftEditor(EditorMapper store, AtlasRead atlas, PolicyFence policy, ObjectMapper json) {
        this.store = store;
        this.atlas = atlas;
        this.policy = policy;
        this.json = json;
    }

    Listing list(String login, String workspace) {
        return policy.protect(epoch -> {
            var space = admin(login, workspace);
            var target = new Target(space.id(), accountId(login), null);
            return new Listing(space.key(), store.drafts(target).stream().map(row -> project(row, List.of())).toList());
        });
    }

    Draft get(String login, String workspace, String id) {
        return policy.protect(epoch -> get(target(login, workspace, id)));
    }

    /** 在授权锁内同时提交工作稿及审计。重新提交相同工作内容时可读取原回执。 */
    Draft save(String login, String workspace, String id, Save command) {
        if (command == null || command.revision() < 0) throw ApiError.invalid(PublicationErrorCode.DRAFT_REVISION);
        DraftContent content = checked(command.content());
        String payload = json.writeValueAsString(content);
        Base base = command.base();
        if (base != null && (base.id() == null || base.version() <= 0 || base.release() <= 0)) {
            throw ApiError.invalid(PublicationErrorCode.DRAFT_BASE);
        }
        return policy.change(() -> {
            Target target = target(login, workspace, id);
            DraftRow current = store.draft(target);
            if (current != null && Objects.equals(base, provenance(current))
                    && json.readTree(current.payload()).equals(json.valueToTree(content))) return get(target);
            var head = atlas.exploreHead(target.space());
            var catalog = head == null ? null : atlas.catalogAt(target.space(), head.id());
            if (catalog == null || !catalog.path("topics").path(content.topic())
                    .path("domains").has(content.domain())) throw ApiError.invalid(PublicationErrorCode.DRAFT_CLASSIFICATION);
            if (current == null) {
                if (command.revision() != 0 || store.draftExists(target)) throw ApiError.missing();
                Long origin = base == null ? null : store.base(target, cardId(base.id()), base.version(), base.release(), content.type());
                if (base != null && origin == null) throw ApiError.missing();
                store.insertDraft(target, payload, origin, base == null ? null : base.release());
            } else {
                if (!Objects.equals(base, provenance(current))
                        || !content.type().equals(project(current, List.of()).content().type())
                        || store.updateDraft(target, payload, command.revision()) != 1) throw ApiError.draftConflict();
            }
            Draft result = get(target);
            store.audit(target, "SAVE_WORKING_DRAFT", id + "@" + result.revision());
            return result;
        }, ignored -> false);
    }

    /** PNG 先在事务外限制尺寸并剥离原图元数据，随后校验草稿归属和许可。 */
    Image addImage(String login, String workspace, String id, String asset, String caption, String alt,
                      Reuse reuse, String sourceUrl, String permissionNote, byte[] bytes) {
        String source = sourceUrl == null || sourceUrl.isBlank() ? null : sourceUrl.strip();
        if (reuse == null || reuse == Reuse.LICENSED && source == null) throw ApiError.invalid(PublicationErrorCode.DRAFT_SOURCE_REQUIRED);
        if (source != null && !publicAddress(source)) throw ApiError.invalid(PublicationErrorCode.DRAFT_SOURCE_URL);
        var metadata = new ImageRow(requireResourceUuid(asset), text(caption, 200), text(alt, 400), reuse.code, source, text(permissionNote, 400));
        policy.protect(epoch -> target(login, workspace, id));
        byte[] image = normalizePng(bytes);
        byte[] digest = digest(image, json.writeValueAsBytes(metadata));
        return policy.change(() -> {
            Target target = target(login, workspace, id);
            if (store.draft(target) == null) throw ApiError.missing();
            var existing = store.imageDigest(target, metadata.id());
            if (existing != null) {
                if (!MessageDigest.isEqual(existing.bytes(), digest)) throw ApiError.draftConflict();
                return Image.from(metadata);
            }
            if (store.images(target).size() >= MAX_DRAFT_IMAGES) throw ApiError.invalid(PublicationErrorCode.DRAFT_IMAGE_COUNT);
            store.insertImage(target, metadata, digest, image);
            store.audit(target, "ATTACH_DRAFT_IMAGE", metadata.id());
            return Image.from(metadata);
        }, ignored -> false);
    }

    byte[] image(String login, String workspace, String id, String asset) {
        return policy.protect(epoch -> {
            Target target = target(login, workspace, id);
            if (store.draft(target) == null) throw ApiError.missing();
            var image = store.image(target, requireResourceUuid(asset));
            if (image == null) throw ApiError.missing();
            return image.bytes();
        });
    }

    Draft get(Target target) {
        DraftRow row = store.draft(target);
        if (row == null) throw ApiError.missing();
        return project(row, store.images(target));
    }

    private Draft project(DraftRow row, List<ImageRow> images) {
        return new Draft(row.id(), row.revision(), provenance(row), json.readValue(row.payload(), DraftContent.class),
                images.stream().map(Image::from).toList());
    }

    private Base provenance(DraftRow row) {
        return row.baseId() == null ? null : new Base(row.baseId(), row.baseVersion(), row.baseRelease());
    }

    Target target(String login, String workspace, String id) {
        return new Target(admin(login, workspace).id(), accountId(login), requireResourceUuid(id));
    }

    PolicyFence.Access admin(String login, String workspace) {
        var access = policy.require(login, workspace);
        if (!access.admin()) throw ApiError.forbidden();
        return access;
    }

    long accountId(String login) {
        return policy.actor(login).id();
    }

    static List<String> expectedFields(String type) {
        try {
            return DraftContentRules.expectedFields(type);
        } catch (DraftContentRules.Invalid invalid) {
            throw ApiError.invalid(PublicationErrorCode.forDraftRule(invalid.key()), invalid);
        }
    }

    /** 送审继续用原错误契约，正文规则与 V2 共用。 */
    static void requireComplete(DraftContent content) {
        try {
            DraftContentRules.requireComplete(content);
        } catch (DraftContentRules.Invalid invalid) {
            throw ApiError.invalid(PublicationErrorCode.forDraftRule(invalid.key()), invalid);
        }
    }

    DraftContent checked(DraftContent content) {
        try {
            return DraftContentRules.checked(content);
        } catch (DraftContentRules.Invalid invalid) {
            throw ApiError.invalid(PublicationErrorCode.forDraftRule(invalid.key()), invalid);
        }
    }

    private String text(String value, int max) {
        if (value == null || value.isBlank() || value.strip().length() > max) throw ApiError.invalid(PublicationErrorCode.DRAFT_FIELD_LENGTH);
        return value.strip();
    }

    private boolean publicAddress(String value) {
        if (value.length() > 512) return false;
        try {
            URI uri = URI.create(value);
            return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private byte[] normalizePng(byte[] bytes) {
        if (bytes.length == 0 || bytes.length > MAX_PNG_BYTES) throw ApiError.invalid(PublicationErrorCode.DRAFT_PNG_SIZE);
        var readers = ImageIO.getImageReadersByFormatName("PNG");
        var reader = readers.next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes));
             var output = new ByteArrayOutputStream()) {
            reader.setInput(input, true, true);
            if (reader.getWidth(0) > MAX_IMAGE_EDGE || reader.getHeight(0) > MAX_IMAGE_EDGE) {
                throw ApiError.invalid(PublicationErrorCode.DRAFT_PNG_EDGE);
            }
            ImageIO.write(reader.read(0), "PNG", output);
            if (output.size() > MAX_PNG_BYTES) throw ApiError.invalid(PublicationErrorCode.DRAFT_PNG_PROCESSED_SIZE);
            return output.toByteArray();
        } catch (IOException invalid) {
            throw ApiError.invalid(PublicationErrorCode.DRAFT_PNG_DECODE);
        } finally {
            reader.dispose();
        }
    }

    private byte[] digest(byte[] image, byte[] metadata) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(metadata);
            return digest.digest(image);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
