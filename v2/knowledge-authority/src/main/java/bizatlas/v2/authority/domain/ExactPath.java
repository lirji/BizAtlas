package bizatlas.v2.authority.domain;

import java.util.List;

/** 固定到单发行的有向多跳路径，引用提供精确端点与关系版本。 */
public record ExactPath(List<ExactKnowledge> nodes, List<ExactKnowledge> relations) {
    private static final int MAX_HOPS = 3;
    private static final String INVALID = "图谱路径需有一至三条精确关系及对应端点";

    public static ExactPath parse(String sequence, List<String> nodes, List<String> relations) {
        if (relations == null || relations.isEmpty() || relations.size() > MAX_HOPS
                || nodes == null || nodes.size() != relations.size() + 1) {
            throw new IllegalArgumentException(INVALID);
        }
        return new ExactPath(nodes.stream().map(ref -> exact(sequence, ref)).toList(),
                relations.stream().map(ref -> exact(sequence, ref)).toList());
    }

    private static ExactKnowledge exact(String sequence, String ref) {
        int at = ref == null ? -1 : ref.indexOf('@');
        if (at < 1 || ref.length() > 202) {
            throw new IllegalArgumentException(INVALID);
        }
        return ExactKnowledge.parse(sequence, ref.substring(0, at), ref.substring(at + 1));
    }
}
