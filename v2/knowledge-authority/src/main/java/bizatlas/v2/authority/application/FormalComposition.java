package bizatlas.v2.authority.application;

import java.util.List;
import java.util.HashSet;

import bizatlas.v2.authority.domain.ExactKnowledge;
import com.fasterxml.jackson.annotation.JsonInclude;

/** 从同一探索头选定关系及集合，随精确卡片联合复核、发行。 */
public record FormalComposition(Relation relation, Bundle bundle, List<Entry> entries,
                                List<FormalReviewStore.Evidence> evidence,
                                @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Relation> additionalRelations,
                                @JsonInclude(JsonInclude.Include.NON_EMPTY) List<BundleEntries> additionalBundles) {
    public static final int MAX_SELECTION = 8;

    /** 空选择保留既有单卡行为。选择用稳定编码和精确版本，不能随探索头静默改选。 */
    public record Selection(ExactKnowledge relation, ExactKnowledge bundle,
                            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ExactKnowledge> additionalRelations,
                            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ExactKnowledge> additionalBundles) {
        public static Selection parse(List<String> relations, List<String> bundles) {
            if (relations.isEmpty() && bundles.isEmpty()) return null;
            var exactRelations = references(relations);
            var exactBundles = references(bundles);
            return new Selection(exactRelations.getFirst(), exactBundles.getFirst(),
                    exactRelations.subList(1, exactRelations.size()), exactBundles.subList(1, exactBundles.size()));
        }

        private static List<ExactKnowledge> references(List<String> values) {
            if (values.isEmpty() || values.size() > MAX_SELECTION) throw new IllegalArgumentException();
            var ids = new HashSet<String>();
            return values.stream().map(value -> {
                var exact = ExactKnowledge.parseReference(1, value);
                if (!ids.add(exact.knowledgeId())) throw new IllegalArgumentException();
                return exact;
            }).toList();
        }
    }

    /** 选集主项和附加项同属一次提交，分开保存以兼容既有单选复核摘要。 */
    public record BundleEntries(Bundle bundle, List<Entry> entries) {}

    /** 包含选择当时的准确端点和条件，证据与结构变更会使原复核失效。 */
    public record Relation(long id, String key, long version, String type, String source, String target, String reason,
                           String conditions, String strength, Boolean primary, String inheritPaths, String overridePaths,
                           String validFrom, String validUntil, String assertion) {}

    public record Bundle(long id, String key, long version, String title) {}

    /** 固定树结构、成员目标、显示及适用性参与复核摘要。 */
    public record Entry(String key, String parent, int position, EntryKind kind, String label,
                        String member, String memberRole, String conditions, String note, boolean eligible) {}

    /** 保留存量集合词表。首次联合发行的可接受类型由成员资格判定。 */
    public enum EntryKind {
        GROUP("GROUP"), PLANNED("PLANNED"), CARD("CARD"), RELATION("RELATION"), DEPENDENCY("DEPENDENCY");

        private final String code;

        EntryKind(String code) { this.code = code; }

        @com.fasterxml.jackson.annotation.JsonValue public String code() { return code; }
    }
}
