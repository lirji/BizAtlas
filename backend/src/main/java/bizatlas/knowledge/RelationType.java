package bizatlas.knowledge;

import java.util.Arrays;

/** 关系编码与交换协议一致。对读取端未知的编码可按原值展示，不参与已知关系规则。 */
enum RelationType {
    CONTAINS("CONTAINS"), HAS_SCENARIO("HAS_SCENARIO"), REALIZED_BY("REALIZED_BY"), GOVERNS("GOVERNS"),
    REQUIRES("REQUIRES"), RELATED_TO("RELATED_TO"), CONFLICTS_WITH("CONFLICTS_WITH"),
    ALTERNATIVE_TO("ALTERNATIVE_TO"), VARIANT_OF("VARIANT_OF"), SUPERSEDED_BY("SUPERSEDED_BY"), REFERENCES("REFERENCES");

    private final String code;

    RelationType(String code) { this.code = code; }

    String code() { return code; }

    boolean matches(Object raw) { return code.equals(raw); }

    static RelationType fromCode(Object raw) {
        return Arrays.stream(values()).filter(type -> type.matches(raw)).findFirst().orElse(null);
    }
}
