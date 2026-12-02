package bizatlas.catalog;

import java.text.Normalizer;
import java.util.Locale;

/** 词表别名和在线查询使用同一归一化规则，保证原有索引和查询兼容。 */
public final class SearchText {
    private SearchText() {}

    /** 匹配全半角与大小写前保留已发行词表所采用的 NFKC。 */
    public static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
    }
}
