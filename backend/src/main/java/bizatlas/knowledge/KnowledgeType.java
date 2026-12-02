package bizatlas.knowledge;

import java.util.Arrays;

/** 十二种知识采用冻结协议编码，展示栏目可在此基础上扩展。 */
public enum KnowledgeType {
    CAPABILITY("CAPABILITY"), SCENARIO("SCENARIO"), FUNCTION("FUNCTION"), UX_PATTERN("UX_PATTERN"),
    RULE("RULE"), FLOW("FLOW"), METRIC("METRIC"), DOMAIN_MODEL("DOMAIN_MODEL"),
    ACCESS_PATTERN("ACCESS_PATTERN"), TECHNIQUE("TECHNIQUE"), CHECK("CHECK"), CASE("CASE");

    private final String code;

    KnowledgeType(String code) { this.code = code; }

    public String code() { return code; }

    /** 从交换或编辑输入解析精确编码，由调用方决定无效输入的响应。 */
    public static KnowledgeType fromCode(String raw) {
        return Arrays.stream(values()).filter(type -> type.code.equals(raw)).findFirst().orElse(null);
    }
}
