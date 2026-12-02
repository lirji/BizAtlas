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
import bizatlas.identity.PolicyFence;
import bizatlas.knowledge.AtlasRead;
import bizatlas.knowledge.KnowledgeType;

import static bizatlas.common.RequestIds.requireResourceUuid;
import static bizatlas.knowledge.AtlasRead.*;
import static bizatlas.publication.EditorMapper.*;

/** 保存审核前工作态。正式知识版本由后续送审动作生成，避免与种子版本互相占号。 */
@Service
class DraftEditor {
    private static final int MAX_PNG_BYTES = 2 * 1024 * 1024;
    private static final int MAX_IMAGE_EDGE = 4096;
    private static final int MAX_DRAFT_IMAGES = 8;
    private static final Set<String> CAPABILITY_LEVELS = Set.of("L1", "L2", "L3");
    private static final Map<KnowledgeType, Set<String>> BODY_FIELDS = Map.ofEntries(
            Map.entry(KnowledgeType.CAPABILITY, Set.of("level", "outcome", "boundary")),
            Map.entry(KnowledgeType.SCENARIO, Set.of("actorTrigger", "path", "outcome")),
            Map.entry(KnowledgeType.FUNCTION, Set.of("inputs", "behavior", "outcome")),
            Map.entry(KnowledgeType.RULE, Set.of("condition", "decision", "counterexample")),
            Map.entry(KnowledgeType.FLOW, Set.of("startEnd", "steps", "branches")),
            Map.entry(KnowledgeType.UX_PATTERN, Set.of("task", "navigation", "layout", "elements", "actions", "states", "permissions")),
            Map.entry(KnowledgeType.METRIC, Set.of("calculation", "population", "exclusions")),
            Map.entry(KnowledgeType.DOMAIN_MODEL, Set.of("entities", "identity", "invariants")),
            Map.entry(KnowledgeType.ACCESS_PATTERN, Set.of("subjects", "policy", "denials")),
            Map.entry(KnowledgeType.TECHNIQUE, Set.of("fit", "mechanism", "tradeoff")),
            Map.entry(KnowledgeType.CHECK, Set.of("setup", "action", "assertions")),
            Map.entry(KnowledgeType.CASE, Set.of("context", "observation", "limits")));

    record Base(String id, long version, long release) {}
    record Content(String title, String summary, String scope, String type, String topic, String domain,
                   Map<String, String> fields, List<Block> blocks) {}
    enum BlockKind { TEXT, TABLE, FLOW, CASE, PROTOTYPE }
    record Block(BlockKind kind, String title, List<String> columns, List<List<String>> rows) {}
    record Save(long revision, Base base, Content content) {}
    /** 图片接口仅披露元数据，原图和摘要由单独的持久化读取负责。 */
    record Image(String id, String caption, String alt, String reuse, String sourceUrl, String permissionNote) {
        static Image from(ImageRow row) {
            return new Image(row.id(), row.caption(), row.alt(), row.reuse(), row.sourceUrl(), row.permissionNote());
        }
    }
    record Draft(String id, long revision, Base base, Content content, List<Image> images) {}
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
        if (command == null || command.revision() < 0) throw PublicationProblems.invalid("draft.revision");
        Content content = checked(command.content());
        String payload = json.writeValueAsString(content);
        Base base = command.base();
        if (base != null && (base.id() == null || base.version() <= 0 || base.release() <= 0)) {
            throw PublicationProblems.invalid("draft.base");
        }
        return policy.change(() -> {
            Target target = target(login, workspace, id);
            DraftRow current = store.draft(target);
            if (current != null && Objects.equals(base, provenance(current))
                    && json.readTree(current.payload()).equals(json.valueToTree(content))) return get(target);
            var head = atlas.exploreHead(target.space());
            var catalog = head == null ? null : atlas.catalogAt(target.space(), head.id());
            if (catalog == null || !catalog.path("topics").path(content.topic())
                    .path("domains").has(content.domain())) throw PublicationProblems.invalid("draft.classification");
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
        if (reuse == null || reuse == Reuse.LICENSED && source == null) throw PublicationProblems.invalid("draft.source-required");
        if (source != null && !publicAddress(source)) throw PublicationProblems.invalid("draft.source-url");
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
            if (store.images(target).size() >= MAX_DRAFT_IMAGES) throw PublicationProblems.invalid("draft.image-count");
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
        return new Draft(row.id(), row.revision(), provenance(row), json.readValue(row.payload(), Content.class),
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
        return bodyFields(type).stream().sorted().toList();
    }

    /** 工作稿允许不完整，送审时必须补齐类型、摘要和适用范围。 */
    static void requireComplete(Content content) {
        if (content.summary().isBlank() || content.scope().isBlank()
                || !content.fields().keySet().containsAll(bodyFields(content.type()))) {
            throw PublicationProblems.invalid("draft.type");
        }
    }

    Content checked(Content raw) {
        var allowedFields = bodyFields(raw == null ? null : raw.type());
        var fields = new TreeMap<String, String>();
        if (raw.fields() != null) raw.fields().forEach((key, value) -> {
            if (!allowedFields.contains(key)) throw PublicationProblems.invalid("draft.incomplete");
            if (value == null || value.isBlank()) return;
            String checked = text(value, 8000);
            if ("level".equals(key) && !CAPABILITY_LEVELS.contains(checked)) throw PublicationProblems.invalid("draft.fields");
            fields.put(key, checked);
        });
        return new Content(text(raw.title(), 240), optional(raw.summary(), 2000), optional(raw.scope(), 2000),
                raw.type(), text(raw.topic(), 191), text(raw.domain(), 191), fields, checkedBlocks(raw.blocks()));
    }

    private static Set<String> bodyFields(String raw) {
        var type = KnowledgeType.fromCode(raw);
        if (type == null) throw PublicationProblems.invalid("draft.level");
        return BODY_FIELDS.get(type);
    }

    /** 限定块及单元格规模，由使用端按种类渲染为纯文本、表格或步骤。 */
    private List<Block> checkedBlocks(List<Block> blocks) {
        if (blocks == null) return List.of();
        if (blocks.size() > 12) throw PublicationProblems.invalid("draft.block-count");
        var result = new ArrayList<Block>();
        for (var block : blocks) {
            if (block == null || block.kind() == null || block.columns() == null || block.rows() == null) {
                throw PublicationProblems.invalid("draft.block-shape");
            }
            int width = block.columns().size();
            if (width < 1 || width > 6 || block.rows().isEmpty() || block.rows().size() > 20
                    || (block.kind() != BlockKind.TABLE && width != 1)) {
                throw PublicationProblems.invalid("draft.block-size");
            }
            var columns = block.columns().stream().map(column -> text(column, 80)).toList();
            var rows = new ArrayList<List<String>>();
            for (var row : block.rows()) {
                if (row == null || row.size() != width) throw PublicationProblems.invalid("draft.block-width");
                rows.add(row.stream().map(cell -> text(cell, width == 1 ? 2000 : 500)).toList());
            }
            result.add(new Block(block.kind(), text(block.title(), 120), columns, rows));
        }
        return result;
    }

    private String text(String value, int max) {
        if (value == null || value.isBlank() || value.strip().length() > max) throw PublicationProblems.invalid("draft.field-length");
        return value.strip();
    }

    private String optional(String value, int max) {
        return value == null || value.isBlank() ? "" : text(value, max);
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
        if (bytes.length == 0 || bytes.length > MAX_PNG_BYTES) throw PublicationProblems.invalid("draft.png-size");
        var readers = ImageIO.getImageReadersByFormatName("PNG");
        var reader = readers.next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes));
             var output = new ByteArrayOutputStream()) {
            reader.setInput(input, true, true);
            if (reader.getWidth(0) > MAX_IMAGE_EDGE || reader.getHeight(0) > MAX_IMAGE_EDGE) {
                throw PublicationProblems.invalid("draft.png-edge");
            }
            ImageIO.write(reader.read(0), "PNG", output);
            if (output.size() > MAX_PNG_BYTES) throw PublicationProblems.invalid("draft.png-processed-size");
            return output.toByteArray();
        } catch (IOException invalid) {
            throw PublicationProblems.invalid("draft.png-decode");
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
