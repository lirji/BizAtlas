package bizatlas.v2.assistant;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 核对原句中的具体算例和题面业务数量，避免把来源自己的数字用作本题结果。 */
final class AnswerExampleScope {
    private static final String NUMBER = "(?<![A-Za-z0-9.])([0-9]+(?:\\.[0-9]+)?)(?![A-Za-z0-9.])";
    private static final String COUNT_UNIT = "件|单|笔|条|批|台|箱|张|人|份";
    private static final Pattern VALUE = Pattern.compile(NUMBER);
    private static final Pattern QUANTITY = Pattern.compile(NUMBER + "\\s*(" + COUNT_UNIT + "|元)");
    private static final Pattern EXAMPLE = Pattern.compile("构拟|算例|示例|模拟|样例|举例|例如|假设|假定|试排\\s*[Vv][0-9]+");
    private static final String OPERAND = "[¥$]?\\s*" + NUMBER + "(?:\\s*(?:元|%))?";
    private static final Pattern ARITHMETIC = Pattern.compile(OPERAND + "\\s*(?:[×÷*]\\s*" + OPERAND
            + "|[/+−-]\\s*" + OPERAND + "\\s*[=≈])");
    private static final Pattern COUNT_LEDGER = Pattern.compile(
            "(?:收货|已匹配|入库|发票|短拣|实拣|已拣|库存|报废|返工|复检)\\s*" + NUMBER + "(?!\\s*(?:%|元))");
    private static final Pattern LIMIT_BEFORE = Pattern.compile(
            "(?:至少|至多|最多|最少|最高|最低|上限|下限|阈值|不足|不满|不少于|不低于"
                    + "|超过|多于|少于|大于|小于|高于|低于|[≤≥<>])(?:为|是)?\\s*$");
    private static final Pattern LIMIT_AFTER = Pattern.compile("^\\s*(?:上限|下限|及?以上|及?以下|以内|起算)");

    private AnswerExampleScope() {}

    /**
     * 只把明确数值示例、具体算式及可对比的题面数量认作本题不适用的证据。
     * 业务阈值、比例定义和版本编号仍可作普通规则，经审批的独立计算工具不经过这条原文判定。
     */
    static boolean mismatched(String question, String quote) {
        if (question == null || question.isBlank()) return false;
        String source = normalize(quote);
        if (ARITHMETIC.matcher(source).find() || EXAMPLE.matcher(source).find() && VALUE.matcher(source).find()) return true;
        var operands = operands(normalize(question));
        if (operands.isEmpty()) return false;
        var cited = QUANTITY.matcher(source);
        while (cited.find()) {
            var expected = operands.get(cited.group(2));
            if (expected != null && !expected.contains(number(cited.group(1))) && !bound(source, cited.start(), cited.end())) {
                return true;
            }
        }
        // 多个业务数量字段相邻时可判断是同一笔台账示例，即使原句继承了上一句的计量单位。
        boolean hasCount = operands.keySet().stream().anyMatch(unit -> !"元".equals(unit));
        if (!hasCount) return false;
        var ledger = COUNT_LEDGER.matcher(source);
        int fields = 0;
        boolean differs = false;
        while (ledger.find()) {
            fields++;
            var actual = number(ledger.group(1));
            differs |= operands.entrySet().stream().filter(entry -> !"元".equals(entry.getKey()))
                    .noneMatch(entry -> entry.getValue().contains(actual));
        }
        return fields >= 2 && differs;
    }

    private static boolean bound(String source, int numberStart, int unitEnd) {
        return LIMIT_BEFORE.matcher(source).region(0, numberStart).find()
                || LIMIT_AFTER.matcher(source).region(unitEnd, source.length()).find();
    }

    private static Map<String, Set<BigDecimal>> operands(String question) {
        Map<String, Set<BigDecimal>> result = new HashMap<>();
        var values = QUANTITY.matcher(question);
        while (values.find()) {
            result.computeIfAbsent(values.group(2), unit -> new HashSet<>()).add(number(values.group(1)));
        }
        return result;
    }

    private static BigDecimal number(String value) {
        return new BigDecimal(value).stripTrailingZeros();
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC);
    }
}
