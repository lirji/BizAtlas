package bizatlas.common;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** 组装有顺序的读投影和 Mapper 参数，同时保留契约要求显式返回的空值。 */
public final class Rows {
    private static final Set<String> EXPLICIT_NULL_FIELDS = Set.of("nextCursor", "parentKey");

    private Rows() {}

    /** 按成对的字段名和值组装，便于原样生成稳定 JSON 和绑定 SQL 参数。 */
    public static Map<String, Object> row(Object... fields) {
        var values = new LinkedHashMap<String, Object>();
        for (int i = 0; i < fields.length; i += 2) {
            String field = (String) fields[i];
            if (fields[i + 1] != null || EXPLICIT_NULL_FIELDS.contains(field)) {
                values.put(field, fields[i + 1]);
            }
        }
        return values;
    }

    /** MyBatis 对整数列的具体 Number 实现随列宽而变，调用方统一按长整数读取。 */
    public static long number(Map<String, Object> row, String field) {
        return ((Number) row.get(field)).longValue();
    }

    /** 字符列直接保持 SQL 投影值，包括可空值。 */
    public static String string(Map<String, Object> row, String field) {
        return (String) row.get(field);
    }
}
