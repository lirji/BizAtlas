package bizatlas.v2.assistant;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** 本机试算的数值边界。识别到数量就限制外发，只有无歧义的十进制才交给各场景解析。 */
final class TrialNumbers {
    private static final String CHINESE = "[零〇一二两三四五六七八九十百千万亿壹贰叁肆伍陆柒捌玖拾佰仟]";
    private static final Pattern QUANTITY = Pattern.compile("\\p{N}|" + CHINESE + "(?:人|单|元|件|箱|台|套|批|包|千克|公斤|吨)");
    private static final Pattern MINUTES = Pattern.compile("(?:\\p{N}|" + CHINESE + ")分钟");
    private static final Pattern COMPATIBILITY_NUMBER = Pattern.compile("[\\p{N}&&[^0-9０-９]]");
    private static final Pattern SPLIT_NUMBER = Pattern.compile("[0-9]\\s+[0-9.]|\\.\\s+[0-9]");

    private TrialNumbers() {}

    /** 归一化前识别数值字符，避免罗马数字等转成字母后绕开本机限制。 */
    static boolean containsQuantity(String question) {
        return QUANTITY.matcher(question.replaceAll("(?U)\\s+", "")).find();
    }

    /** 中文数字和不支持计算的数值写法也属于本机排程输入。 */
    static boolean containsMinutes(String question) {
        return MINUTES.matcher(question.replaceAll("(?U)\\s+", "")).find();
    }

    /** 计算只接受半角和全角十进制数字，禁止把上标、圈码或隔开的数字拼入操作数。 */
    static boolean ambiguous(String question) {
        return COMPATIBILITY_NUMBER.matcher(question).find()
                || SPLIT_NUMBER.matcher(Normalizer.normalize(question, Normalizer.Form.NFKC)).find();
    }
}
