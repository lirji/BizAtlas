package bizatlas.draft;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import bizatlas.draft.DraftContent.Block;
import bizatlas.draft.DraftContent.BlockKind;

/** 两版编辑服务共用正文规范，适配器各自负责将校验键映射到 HTTP。 */
public final class DraftContentRules {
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

    private DraftContentRules() {}

    /** 提供知识类型原有的结构化正文键。 */
    public static List<String> expectedFields(String type) {
        return bodyFields(type).stream().sorted().toList();
    }

    /** 工作稿允许不完整，送审时必须补齐类型、摘要和适用范围。 */
    public static void requireComplete(DraftContent content) {
        if (content.summary().isBlank() || content.scope().isBlank()
                || !content.fields().keySet().containsAll(bodyFields(content.type()))) {
            throw new Invalid("draft.type");
        }
    }

    /** 规范化作者输入，沿用原字段范围及结构化块预算。 */
    public static DraftContent checked(DraftContent raw) {
        var allowedFields = bodyFields(raw == null ? null : raw.type());
        var fields = new TreeMap<String, String>();
        if (raw.fields() != null) raw.fields().forEach((key, value) -> {
            if (!allowedFields.contains(key)) throw new Invalid("draft.incomplete");
            if (value == null || value.isBlank()) return;
            String checked = text(value, 8000);
            if ("level".equals(key) && !CAPABILITY_LEVELS.contains(checked)) throw new Invalid("draft.fields");
            fields.put(key, checked);
        });
        return new DraftContent(text(raw.title(), 240), optional(raw.summary(), 2000), optional(raw.scope(), 2000),
                raw.type(), text(raw.topic(), 191), text(raw.domain(), 191), fields, checkedBlocks(raw.blocks()));
    }

    private static Set<String> bodyFields(String raw) {
        Set<String> fields = raw == null ? null : BODY_FIELDS.get(raw);
        if (fields == null) throw new Invalid("draft.level");
        return fields;
    }

    /** 限定块及单元格规模，由使用端按种类渲染为纯文本、表格或步骤。 */
    private static List<Block> checkedBlocks(List<Block> blocks) {
        if (blocks == null) return List.of();
        if (blocks.size() > 12) throw new Invalid("draft.block-count");
        var result = new ArrayList<Block>();
        for (var block : blocks) {
            if (block == null || block.kind() == null || block.columns() == null || block.rows() == null) {
                throw new Invalid("draft.block-shape");
            }
            int width = block.columns().size();
            if (width < 1 || width > 6 || block.rows().isEmpty() || block.rows().size() > 20
                    || (block.kind() != BlockKind.TABLE && width != 1)) {
                throw new Invalid("draft.block-size");
            }
            var columns = block.columns().stream().map(column -> text(column, 80)).toList();
            var rows = new ArrayList<List<String>>();
            for (var row : block.rows()) {
                if (row == null || row.size() != width) throw new Invalid("draft.block-width");
                rows.add(row.stream().map(cell -> text(cell, width == 1 ? 2000 : 500)).toList());
            }
            result.add(new Block(block.kind(), text(block.title(), 120), columns, rows));
        }
        return result;
    }

    private static String text(String value, int max) {
        if (value == null || value.isBlank() || value.strip().length() > max) throw new Invalid("draft.field-length");
        return value.strip();
    }

    private static String optional(String value, int max) {
        return value == null || value.isBlank() ? "" : text(value, max);
    }

    /** 保留稳定文案键，调用方负责对外错误契约。 */
    public static final class Invalid extends RuntimeException {
        private final String key;

        private Invalid(String key) {
            super(key);
            this.key = key;
        }

        /** 原作者空间提示的稳定键。 */
        public String key() {
            return key;
        }
    }
}
