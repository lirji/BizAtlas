package bizatlas.v2.contracts;

import java.text.Normalizer;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.TreeMap;

import bizatlas.contract.error.ErrorCode;
import bizatlas.contract.error.ValidationException;

/** 浏览器分面契约。维度与取值编码用于授权检索和游标，界面标签可独立演进。 */
public final class SearchFacets {
    public static final String VIEW = "facets";
    /** 分面权威回执与 Search 续页使用相同的固定窗口。 */
    public static final int PAGE_SIZE = 20;
    /** 为有精确系统名称命中的查询保留少量结构化候选。 */
    public static final int STRUCTURED_LIMIT = 4;
    private static final Pattern STRUCTURED_QUERY = Pattern.compile(
            "知识包|系统全景|系统总览|系统规划|架构设计|模块梳理|模块组成|系统构成|系统选型|\\bresearch pack\\b|\\bsystem overview\\b|\\bmodule\\.[a-z0-9.-]+",
            Pattern.CASE_INSENSITIVE);

    /** 只在用户明确查系统、模块或知识包时向权威请求附加候选。 */
    public static boolean structuredQuery(String query) {
        return STRUCTURED_QUERY.matcher(Normalizer.normalize(query, Normalizer.Form.NFKC)).find();
    }
    public static final String TYPE = "type";
    public static final String EVIDENCE = "evidence";
    public static final String SOURCE = "source";
    public static final String UNASSESSED = "UNASSESSED";
    public static final List<String> DIMENSIONS = List.of("domain", "industry", "terminal", "role", "mode", TYPE, EVIDENCE, SOURCE);
    private static final int MAX_VALUES_PER_DIMENSION = 20;
    private static final int MAX_CODE_LENGTH = 191;

    private SearchFacets() {}

    /** 规范化维度和同维取值顺序，使同一条件的续页签名稳定。调用边界各自映射错误。 */
    public static Map<String, List<String>> normalize(Map<String, List<String>> filters) {
        var normalized = new TreeMap<String, List<String>>();
        filters.forEach((dimension, values) -> {
            if (!DIMENSIONS.contains(dimension) || values == null || values.isEmpty() || values.size() > MAX_VALUES_PER_DIMENSION
                    || values.stream().anyMatch(value -> value == null || value.isEmpty() || value.length() > MAX_CODE_LENGTH
                            || value.codePoints().anyMatch(Character::isISOControl))) {
                throw new ValidationException(RequestError.FILTER_INVALID);
            }
            normalized.put(dimension, values.stream().distinct().sorted().toList());
        });
        return Collections.unmodifiableMap(normalized);
    }

    public record Facet(String dimension, List<Bucket> buckets) {}
    public record Bucket(String code, String label, int count) {}

    private enum RequestError implements ErrorCode {
        FILTER_INVALID("SEARCH_FACET_FILTER_INVALID", "筛选维度或取值超出范围");

        private final String code;
        private final String message;
        RequestError(String code, String message) { this.code = code; this.message = message; }
        @Override public String code() { return code; }
        @Override public String message() { return message; }
        @Override public FailureCategory category() { return FailureCategory.VALIDATION; }
    }
}
