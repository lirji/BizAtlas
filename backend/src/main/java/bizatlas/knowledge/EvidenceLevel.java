package bizatlas.knowledge;

/** 冻结业务编码用于匹配知识交换和历史记录。 */
public enum EvidenceLevel {
    E0("E0"), E1("E1"), E2("E2"), DISPUTED("DISPUTED");

    private final String code;

    EvidenceLevel(String code) { this.code = code; }

    public String code() { return code; }

    public boolean matches(Object value) { return code.equals(value); }
}
