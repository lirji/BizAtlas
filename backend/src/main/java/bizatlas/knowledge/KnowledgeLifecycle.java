package bizatlas.knowledge;

/** 冻结业务编码用于匹配知识交换和历史记录。 */
public enum KnowledgeLifecycle {
    DRAFT("DRAFT"), IN_REVIEW("IN_REVIEW"), PUBLISHED("PUBLISHED"), DEPRECATED("DEPRECATED"), WITHDRAWN("WITHDRAWN");

    private final String code;

    KnowledgeLifecycle(String code) { this.code = code; }

    public String code() { return code; }

    public boolean matches(Object value) { return code.equals(value); }
}
