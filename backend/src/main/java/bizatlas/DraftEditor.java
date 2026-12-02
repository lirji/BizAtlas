package bizatlas;

import bizatlas.common.ApiError;

import static bizatlas.common.Rows.number;

import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

import static bizatlas.EditorMapper.*;
import static bizatlas.AtlasRead.*;

/** 保存审核前工作态。正式知识版本由后续送审动作生成，避免与种子版本互相占号。 */
@Service
class DraftEditor {
    private static final int MAX_PNG_BYTES = 2 * 1024 * 1024;
    private static final int MAX_IMAGE_EDGE = 4096;
    private static final int MAX_DRAFT_IMAGES = 8;
    private static final Set<String> CAPABILITY_LEVELS = Set.of("L1", "L2", "L3");
    private static final Map<String, Set<String>> BODY_FIELDS = Map.ofEntries(
            Map.entry("CAPABILITY", Set.of("level", "outcome", "boundary")),
            Map.entry("SCENARIO", Set.of("actorTrigger", "path", "outcome")),
            Map.entry("FUNCTION", Set.of("inputs", "behavior", "outcome")),
            Map.entry("RULE", Set.of("condition", "decision", "counterexample")),
            Map.entry("FLOW", Set.of("startEnd", "steps", "branches")),
            Map.entry("UX_PATTERN", Set.of("task", "navigation", "layout", "elements", "actions", "states", "permissions")),
            Map.entry("METRIC", Set.of("calculation", "population", "exclusions")),
            Map.entry("DOMAIN_MODEL", Set.of("entities", "identity", "invariants")),
            Map.entry("ACCESS_PATTERN", Set.of("subjects", "policy", "denials")),
            Map.entry("TECHNIQUE", Set.of("fit", "mechanism", "tradeoff")),
            Map.entry("CHECK", Set.of("setup", "action", "assertions")),
            Map.entry("CASE", Set.of("context", "observation", "limits")));

    record Base(String id, long version, long release) {}
    record Content(String title, String summary, String scope, String type, String topic, String domain,
                   Map<String, String> fields, List<Block> blocks) {}
    enum BlockKind { TEXT, TABLE, FLOW, CASE, PROTOTYPE }
    record Block(BlockKind kind, String title, List<String> columns, List<List<String>> rows) {}
    record Save(long revision, Base base, Content content) {}
    record Draft(String id, long revision, Base base, Content content, List<ImageRow> images) {}
    record Listing(String workspace, List<Draft> items) {}
    enum Reuse {
        ORIGINAL("ORIGINAL"), LICENSED("LICENSED");
        final String code;
        Reuse(String code) { this.code = code; }
    }

    private final EditorMapper store;
    private final AtlasMapper atlas;
    private final PolicyFence policy;
    private final ObjectMapper json;

    DraftEditor(EditorMapper store, AtlasMapper atlas, PolicyFence policy, ObjectMapper json) {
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
        if (command == null || command.revision() < 0) throw ApiError.invalid("草稿修订号无效");
        Content content = checked(command.content());
        String payload = json.writeValueAsString(content);
        Base base = command.base();
        if (base != null && (base.id() == null || base.version() <= 0 || base.release() <= 0)) {
            throw ApiError.invalid("原稿必须有精确知识、版本和发行");
        }
        return policy.change(() -> {
            Target target = target(login, workspace, id);
            DraftRow current = store.draft(target);
            if (current != null && Objects.equals(base, provenance(current))
                    && json.readTree(current.payload()).equals(json.valueToTree(content))) return get(target);
            var head = atlas.release(target.space(), "EXPLORE", null);
            var catalog = head == null ? null : atlas.catalog(number(head, "id"), target.space());
            if (catalog == null || !json.readTree(catalog).path("topics").path(content.topic())
                    .path("domains").has(content.domain())) throw ApiError.invalid("请选择当前词表中的专题与所属领域");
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
    ImageRow addImage(String login, String workspace, String id, String asset, String caption, String alt,
                      Reuse reuse, String sourceUrl, String permissionNote, byte[] bytes) {
        String source = sourceUrl == null || sourceUrl.isBlank() ? null : sourceUrl.strip();
        if (reuse == null || reuse == Reuse.LICENSED && source == null) throw ApiError.invalid("获授权图片需要填写公开来源");
        if (source != null && !publicAddress(source)) throw ApiError.invalid("图片来源须为有效的 HTTPS 地址");
        var metadata = new ImageRow(uuid(asset), text(caption, 200), text(alt, 400), reuse.code, source, text(permissionNote, 400));
        policy.protect(epoch -> target(login, workspace, id));
        byte[] image = normalizePng(bytes);
        byte[] digest = digest(image, json.writeValueAsBytes(metadata));
        return policy.change(() -> {
            Target target = target(login, workspace, id);
            if (store.draft(target) == null) throw ApiError.missing();
            var existing = store.imageDigest(target, metadata.id());
            if (existing != null) {
                if (!MessageDigest.isEqual(existing.bytes(), digest)) throw ApiError.draftConflict();
                return metadata;
            }
            if (store.images(target).size() >= MAX_DRAFT_IMAGES) throw ApiError.invalid("每份工作草稿最多关联 8 张图片");
            store.insertImage(target, metadata, digest, image);
            store.audit(target, "ATTACH_DRAFT_IMAGE", metadata.id());
            return metadata;
        }, ignored -> false);
    }

    byte[] image(String login, String workspace, String id, String asset) {
        return policy.protect(epoch -> {
            Target target = target(login, workspace, id);
            if (store.draft(target) == null) throw ApiError.missing();
            var image = store.image(target, uuid(asset));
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
        return new Draft(row.id(), row.revision(), provenance(row), json.readValue(row.payload(), Content.class), images);
    }

    private Base provenance(DraftRow row) {
        return row.baseId() == null ? null : new Base(row.baseId(), row.baseVersion(), row.baseRelease());
    }

    Target target(String login, String workspace, String id) {
        return new Target(admin(login, workspace).id(), accountId(login), uuid(id));
    }

    PolicyFence.Access admin(String login, String workspace) {
        var access = policy.require(login, workspace);
        if (!access.admin()) throw ApiError.forbidden();
        return access;
    }

    long accountId(String login) {
        var account = atlas.account(login);
        if (account == null) throw ApiError.forbidden();
        return number(account, "id");
    }

    static List<String> expectedFields(String type) {
        if (type == null || !BODY_FIELDS.containsKey(type)) throw ApiError.invalid("请选择有效的知识类型");
        return BODY_FIELDS.get(type).stream().sorted().toList();
    }

    /** 工作稿允许不完整，送审时必须补齐类型、摘要和适用范围。 */
    static void requireComplete(Content content) {
        if (content.summary().isBlank() || content.scope().isBlank()
                || !content.fields().keySet().containsAll(BODY_FIELDS.get(content.type()))) {
            throw ApiError.invalid("请补齐摘要、适用范围和该知识类型的全部正文字段");
        }
    }

    Content checked(Content raw) {
        if (raw == null || raw.type() == null || !BODY_FIELDS.containsKey(raw.type())) {
            throw ApiError.invalid("请选择有效的知识类型");
        }
        var fields = new TreeMap<String, String>();
        if (raw.fields() != null) raw.fields().forEach((key, value) -> {
            if (!BODY_FIELDS.get(raw.type()).contains(key)) throw ApiError.invalid("存在不属于该知识类型的正文字段");
            if (value == null || value.isBlank()) return;
            String checked = text(value, 8000);
            if ("level".equals(key) && !CAPABILITY_LEVELS.contains(checked)) throw ApiError.invalid("能力层级须为 L1 至 L3");
            fields.put(key, checked);
        });
        return new Content(text(raw.title(), 240), optional(raw.summary(), 2000), optional(raw.scope(), 2000),
                raw.type(), text(raw.topic(), 191), text(raw.domain(), 191), fields, checkedBlocks(raw.blocks()));
    }

    /** 限定块及单元格规模，由使用端按种类渲染为纯文本、表格或步骤。 */
    private List<Block> checkedBlocks(List<Block> blocks) {
        if (blocks == null) return List.of();
        if (blocks.size() > 12) throw ApiError.invalid("每张知识最多包含 12 个扩展内容区块");
        var result = new ArrayList<Block>();
        for (var block : blocks) {
            if (block == null || block.kind() == null || block.columns() == null || block.rows() == null) {
                throw ApiError.invalid("扩展区块缺少类型、列或内容");
            }
            int width = block.columns().size();
            if (width < 1 || width > 6 || block.rows().isEmpty() || block.rows().size() > 20
                    || (block.kind() != BlockKind.TABLE && width != 1)) {
                throw ApiError.invalid("请选择允许的列数，并填写 1 至 20 行区块内容");
            }
            var columns = block.columns().stream().map(column -> text(column, 80)).toList();
            var rows = new ArrayList<List<String>>();
            for (var row : block.rows()) {
                if (row == null || row.size() != width) throw ApiError.invalid("所有区块行必须与列数一致");
                rows.add(row.stream().map(cell -> text(cell, width == 1 ? 2000 : 500)).toList());
            }
            result.add(new Block(block.kind(), text(block.title(), 120), columns, rows));
        }
        return result;
    }

    static String uuid(String value) {
        if (value == null || !value.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")) {
            throw ApiError.invalid("草稿或插图标识无效");
        }
        return value;
    }

    private String text(String value, int max) {
        if (value == null || value.isBlank() || value.strip().length() > max) throw ApiError.invalid("必填字段为空或超出长度");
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
        if (bytes.length == 0 || bytes.length > MAX_PNG_BYTES) throw ApiError.invalid("请上传不超过 2 MiB 的 PNG");
        var readers = ImageIO.getImageReadersByFormatName("PNG");
        var reader = readers.next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes));
             var output = new ByteArrayOutputStream()) {
            reader.setInput(input, true, true);
            if (reader.getWidth(0) > MAX_IMAGE_EDGE || reader.getHeight(0) > MAX_IMAGE_EDGE) {
                throw ApiError.invalid("图片宽高均须不超过 4096 像素");
            }
            ImageIO.write(reader.read(0), "PNG", output);
            if (output.size() > MAX_PNG_BYTES) throw ApiError.invalid("处理后的 PNG 超过 2 MiB");
            return output.toByteArray();
        } catch (IOException invalid) {
            throw ApiError.invalid("图片不是可读取的 PNG");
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
