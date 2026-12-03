package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ValidationException;

import java.util.regex.Pattern;

/** 参考空间中的精确知识引用。发行序号始终由调用者显式提供。 */
public record ExactKnowledge(long sequence, String knowledgeId, long version) {
    public static final String WORKSPACE = "reference";
    public static final String CHANNEL = "EXPLORE";
    private static final long MAX_VERSION = 0xffff_ffffL;
    private static final Pattern KNOWLEDGE_ID = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+");

    public ExactKnowledge {
        if (sequence < 1 || sequence > MAX_VERSION || version < 1 || version > MAX_VERSION
                || knowledgeId == null || knowledgeId.length() > 191 || !KNOWLEDGE_ID.matcher(knowledgeId).matches()) {
            throw new ValidationException(KnowledgeErrorCode.INVALID_EXACT_REFERENCE);
        }
    }

    /** 复用旧契约的正整数文本和无符号数据库版本范围。 */
    public static ExactKnowledge parse(String sequence, String knowledgeId, String version) {
        return new ExactKnowledge(parseNumber(sequence), knowledgeId, parseNumber(version));
    }

    /** 发布和精确引用都使用无符号数据库编号。 */
    public static long parseNumber(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,9}")) {
            throw new ValidationException(KnowledgeErrorCode.INVALID_EXACT_REFERENCE);
        }
        long number = Long.parseLong(value);
        if (number > MAX_VERSION) {
            throw new ValidationException(KnowledgeErrorCode.INVALID_EXACT_REFERENCE);
        }
        return number;
    }

    /** 接受检索候选的稳定 ID 和精确版本组合。 */
    public static ExactKnowledge parseReference(long sequence, String candidate) {
        int at = candidate == null ? -1 : candidate.lastIndexOf('@');
        if (at < 1 || candidate.length() > 202) {
            throw new ValidationException(KnowledgeErrorCode.INVALID_EXACT_REFERENCE);
        }
        return new ExactKnowledge(sequence, candidate.substring(0, at), parseNumber(candidate.substring(at + 1)));
    }
}
