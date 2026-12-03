package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.domain.ExactKnowledge;

/** 从同一探索头选定一条关系和一个集合，随精确卡片复核、发行。 */
public record FormalComposition(Relation relation, Bundle bundle, List<Entry> entries,
                                List<FormalReviewStore.Evidence> evidence) {
    /** 空选择保留既有单卡行为。选择用稳定编码和精确版本，不能随探索头静默改选。 */
    public record Selection(ExactKnowledge relation, ExactKnowledge bundle) {
        public static Selection parse(String relation, String bundle) {
            if (relation == null && bundle == null) return null;
            return new Selection(ExactKnowledge.parseReference(1, relation), ExactKnowledge.parseReference(1, bundle));
        }
    }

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
