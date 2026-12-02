package bizatlas.v2.authority.domain;

import java.util.regex.Pattern;

/** 参考空间中的精确知识引用。发行序号始终由调用者显式提供。 */
public record ExactKnowledge(long sequence, String knowledgeId, long version) {
    public static final String WORKSPACE = "reference";
    public static final String CHANNEL = "EXPLORE";
    private static final long MAX_VERSION = 0xffff_ffffL;
    private static final Pattern KNOWLEDGE_ID = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+");
    private static final String INVALID = "需要有效的参考知识 ID、精确发行和版本";

    public ExactKnowledge {
        if (sequence < 1 || sequence > MAX_VERSION || version < 1 || version > MAX_VERSION
                || knowledgeId == null || knowledgeId.length() > 191 || !KNOWLEDGE_ID.matcher(knowledgeId).matches()) {
            throw new IllegalArgumentException(INVALID);
        }
    }

    /** 复用旧契约的正整数文本和无符号数据库版本范围。 */
    public static ExactKnowledge parse(String sequence, String knowledgeId, String version) {
        if (!sequence.matches("[1-9][0-9]{0,9}") || !version.matches("[1-9][0-9]{0,9}")) {
            throw new IllegalArgumentException(INVALID);
        }
        return new ExactKnowledge(Long.parseLong(sequence), knowledgeId, Long.parseLong(version));
    }
}
