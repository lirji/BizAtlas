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
    private static final String COUNT_UNIT = "件|单|笔|条|批|台|箱|张|人|份|个";
    private static final Pattern VALUE = Pattern.compile(NUMBER);
    private static final Pattern QUANTITY = Pattern.compile(NUMBER + "\\s*(" + COUNT_UNIT + "|元)");
    private static final Pattern CURRENCY_AMOUNT = Pattern.compile("([¥$])\\s*" + NUMBER);
    private static final Pattern EXAMPLE = Pattern.compile("构拟|算例|示例|模拟|样例|举例|例如|假设|假定|试排\\s*[Vv][0-9]+");
    private static final String OPERAND = "[¥$]?\\s*" + NUMBER + "(?:\\s*(?:元|%))?";
    private static final Pattern ARITHMETIC = Pattern.compile(OPERAND + "\\s*(?:[×÷*]\\s*" + OPERAND
            + "|[/+−-]\\s*" + OPERAND + "\\s*[=≈])");
    private static final Pattern COUNT_LEDGER = Pattern.compile(
            "(?:收货|已匹配|入库|发票|短拣|实拣|已拣|库存|报废|返工|复检|当日|次日|试排|余量)\\s*"
                    + NUMBER + "(?:\\s*(?:" + COUNT_UNIT + "))?(?!\\s*(?:%|元))");
    private static final Pattern SETTLEMENT_AMOUNT = Pattern.compile(
            "(?:实付|已付|已支付|已退|实际退(?:款)?|已到账|待回收|已回收|净实耗|制造成本|账凭|原总账|子账)"
                    + "\\s*(?:为|[:=])?\\s*(?:[¥$]\\s*)?" + NUMBER + "(?:\\s*元)?(?!\\s*[%‰])");
    private static final Pattern LEDGER_DELTA = Pattern.compile("(?:有|挂|冲减|剩余)\\s*" + NUMBER + "\\s*(?:差异|差额)");
    private static final Pattern LIMIT_BEFORE = Pattern.compile(
            "(?:至少|至多|最多|最少|最高|最低|上限|下限|阈值|不足|不满|不少于|不低于"
                    + "|超过|多于|少于|大于|小于|高于|低于|满|达到|[≤≥<>])(?:为|是)?\\s*$");
    private static final Pattern LIMIT_AFTER = Pattern.compile("^\\s*(?:上限|下限|及?以上|及?以下|以内|起算)");

    private AnswerExampleScope() {}

    /**
     * 明确算例、无题面依据的具体数量及其他记录的已结算金额不能直接作为本题答点。
     * 业务阈值、比例定义和版本编号仍可作普通规则，经审批的独立计算工具不经过这条原文判定。
     */
    static boolean mismatched(String question, String quote) {
        if (question == null || question.isBlank()) return false;
        String source = normalize(quote);
        if (ARITHMETIC.matcher(source).find() || EXAMPLE.matcher(source).find() && VALUE.matcher(source).find()) return true;
        var operands = operands(normalize(question));
        var cited = QUANTITY.matcher(source);
        while (cited.find()) {
            var expected = operands.getOrDefault(cited.group(2), Set.of());
            if (!expected.contains(number(cited.group(1))) && !bound(source, cited.start(), cited.end())) {
                return true;
            }
        }
        var currency = CURRENCY_AMOUNT.matcher(source);
        while (currency.find()) {
            var expected = operands.getOrDefault(currencyUnit(currency.group(1)), Set.of());
            if (!expected.contains(number(currency.group(2))) && !bound(source, currency.start(), currency.end())) {
                return true;
            }
        }
        // 正文省去币种或单位时，以已结算金额的语义及同句多项数量识别原场景台账。
        var settlements = SETTLEMENT_AMOUNT.matcher(source);
        while (settlements.find()) {
            // 相同金额不证明是同一笔交易，已发生的结算仍需本单回执。
            if (!bound(source, settlements.start(1), settlements.end())) {
                return true;
            }
        }
        var differences = LEDGER_DELTA.matcher(source);
        while (differences.find()) {
            if (!bound(source, differences.start(1), differences.end())) return true;
        }
        var ledger = COUNT_LEDGER.matcher(source);
        int fields = 0;
        boolean differs = false;
        while (ledger.find()) {
            if (bound(source, ledger.start(1), ledger.end())) continue;
            fields++;
            var actual = number(ledger.group(1));
            differs |= operands.entrySet().stream().filter(entry -> !"元".equals(entry.getKey()) && !"$".equals(entry.getKey()))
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
        var currencies = CURRENCY_AMOUNT.matcher(question);
        while (currencies.find()) {
            result.computeIfAbsent(currencyUnit(currencies.group(1)), unit -> new HashSet<>()).add(number(currencies.group(2)));
        }
        return result;
    }

    private static String currencyUnit(String currency) {
        return "¥".equals(currency) ? "元" : currency;
    }

    private static BigDecimal number(String value) {
        return new BigDecimal(value).stripTrailingZeros();
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC);
    }
}
