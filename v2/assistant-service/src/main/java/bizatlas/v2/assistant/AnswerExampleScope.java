package bizatlas.v2.assistant;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 核对原句中的具体算例和题面业务数量，避免把来源自己的数字用作本题结果。 */
final class AnswerExampleScope {
    // 千分位的整数部分必须整体匹配，避免单位检查不通过时将 1,234 笔回溯成金额 1。
    private static final String DECIMAL = "(?<![A-Za-z0-9.])[+−-]?(?>[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.[0-9]+)?(?![A-Za-z0-9.])";
    private static final String NUMBER = "(" + DECIMAL + ")";
    private static final String COUNT_UNIT = "(?:增量|新增)?净?(?:订单|单)|件|笔|条|批|台|箱|张|人|份|个|枚(?!举)";
    private static final Pattern VALUE = Pattern.compile(NUMBER);
    private static final Pattern QUANTITY = Pattern.compile("(?:(?<negative>[−-]?)(?<currency>[¥$])\\s*)?"
            + "(?<value>" + DECIMAL + ")(?:\\s*(?<unit>" + COUNT_UNIT + "|元))?");
    private static final Pattern EXAMPLE = Pattern.compile("构拟|算例|示例|模拟|样例|举例|例如|假设|假定|试排\\s*[Vv][0-9]+");
    private static final String OPERAND = "(?:[+−-]?[¥$]\\s*)?" + DECIMAL + "(?:\\s*(?:元|%))?";
    private static final Pattern ARITHMETIC = Pattern.compile(OPERAND + "\\s*(?:[×÷*]\\s*" + OPERAND
            + "|[/+−-]\\s*" + OPERAND + "\\s*[=≈])");
    private static final String DISPOSITION = "返工|返修|报废|放行|释放|入库|发货|核销";
    private static final Pattern CALCULATED_VALUE = Pattern.compile("(?:可复算|(?:计算|复算)(?:为|得|出))\\s*$");
    private static final Pattern DISPOSITION_BEFORE = Pattern.compile(
            "(?:已(?:经)?|最终)(?:批准)?(?:" + DISPOSITION + ")\\s*$");
    private static final Pattern DISPOSITION_AFTER = Pattern.compile(
            "^\\s*(?:已(?:经)?|直接|最终)(?:批准)?(?:" + DISPOSITION + ")");
    private static final Pattern CONDITION_AFTER = Pattern.compile("^\\s*(?:时(?!间|点|期|段|长)|,?\\s*(?:则|方可|才可))");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern COUNT_LEDGER = Pattern.compile(
            "(?:收货|已匹配|入库|发票|短拣|实拣|已拣|库存|报废|返工|复检|当日|次日|试排|余量)\\s*"
                    + NUMBER + "(?:\\s*(?:" + COUNT_UNIT + "))?(?!\\s*(?:%|元))");
    private static final Pattern RECORDED_AMOUNT = Pattern.compile(
            "(?:实付|已付|已支付|已退|实际退(?:款)?|已到账|待回收|已回收|净实耗|制造成本|账凭|原总账|子账|仍挂|暂挂|已挂账)"
                    + "\\s*(?:为|[:=])?\\s*(?:[¥$]\\s*)?" + NUMBER
                    + "(?:\\s*元)?(?!\\s*(?:[%‰]|" + COUNT_UNIT + "))");
    private static final Pattern LEDGER_DELTA = Pattern.compile("(?:有|挂|冲减|剩余)\\s*" + NUMBER + "\\s*(?:差异|差额)");
    private static final Pattern LIMIT_BEFORE = Pattern.compile(
            "(?:至少|至多|最多|最少|最高|最低|上限|下限|阈值|不足|不满|不少于|不低于"
                    + "|超过|多于|少于|大于|小于|高于|低于|满|达到|[≤≥<>])(?:为|是)?\\s*$");
    private static final Pattern LIMIT_AFTER = Pattern.compile("^\\s*(?:上限|下限|及?以上|及?以下|以内|起算)");

    private static final Pattern REGION = Pattern.compile("(?:华[东西南北中]|[东西南北]部?|西南|西北|东北|东南|[A-Za-z])区");

    private AnswerExampleScope() {}

    /**
     * 明确算例、无题面依据的具体数量及其他记录的处置结果不能直接作为本题答点。
     * 业务阈值、比例定义和版本编号仍可作普通规则，经审批的独立计算工具不经过这条原文判定。
     */
    static boolean mismatched(String question, String quote) {
        if (question == null || question.isBlank()) return false;
        String source = normalize(quote);
        if (ARITHMETIC.matcher(source).find() || EXAMPLE.matcher(source).find() && VALUE.matcher(source).find()) return true;
        String normalizedQuestion = normalize(question);
        // 示例与题面即使地区相同，也可能成功、失败目标对调。只保留不依赖具体地区的发布依据。
        if (REGION.matcher(source).find() && WorkflowRecall.releaseRequested(normalizedQuestion)) return true;
        var operands = operands(normalizedQuestion);
        var cited = QUANTITY.matcher(source);
        while (cited.find()) {
            var unit = quantityUnit(cited);
            if (unit == null || bound(source, cited.start(), cited.end())) continue;
            // 同样的数量或金额可以属于其他批次或账单，不能据此沿用已计算或已处置的结论。
            if (!operands.getOrDefault(unit, Set.of()).contains(quantityValue(cited))
                    || recordedValue(source, cited.start(), cited.end(), normalizedQuestion)) return true;
        }
        // 正文省去币种或单位时，金额语义和同句多项数量仍可识别原场景台账。
        var recorded = RECORDED_AMOUNT.matcher(source);
        while (recorded.find()) {
            if (!bound(source, recorded.start(1), recorded.end())) {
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

    private static boolean recordedValue(String source, int start, int end, String question) {
        if (CALCULATED_VALUE.matcher(source).region(0, start).find()) return true;
        var before = DISPOSITION_BEFORE.matcher(source).region(0, start);
        var after = DISPOSITION_AFTER.matcher(source).region(end, source.length());
        int first = before.find() ? before.start() : start;
        int last = after.lookingAt() ? after.end() : end;
        if (first == start && last == end) return false;
        if (!CONDITION_AFTER.matcher(source).region(last, source.length()).lookingAt()) return true;
        // 题面明确给出的同一数量和处置可以作为前提，处置结论仍须业务回执。
        String condition = WHITESPACE.matcher(source.substring(first, last)).replaceAll("");
        var stated = Pattern.compile("(?<!未|没有|并非|不是)" + Pattern.quote(condition));
        return !stated.matcher(WHITESPACE.matcher(question).replaceAll("")).find();
    }

    private static boolean bound(String source, int numberStart, int unitEnd) {
        return LIMIT_BEFORE.matcher(source).region(0, numberStart).find()
                || LIMIT_AFTER.matcher(source).region(unitEnd, source.length()).find();
    }

    private static Map<String, Set<BigDecimal>> operands(String question) {
        Map<String, Set<BigDecimal>> result = new HashMap<>();
        var values = QUANTITY.matcher(question);
        while (values.find()) {
            var unit = quantityUnit(values);
            if (unit != null) result.computeIfAbsent(unit, ignored -> new HashSet<>()).add(quantityValue(values));
        }
        return result;
    }

    private static String quantityUnit(Matcher quantity) {
        var currency = quantity.group("currency");
        if (currency != null) return "¥".equals(currency) ? "元" : currency;
        var unit = quantity.group("unit");
        return unit == null ? null : unit.replace("订单", "单");
    }

    private static BigDecimal quantityValue(Matcher quantity) {
        var value = number(quantity.group("value"));
        var negative = quantity.group("negative");
        return negative == null || negative.isEmpty() ? value : value.abs().negate();
    }

    private static BigDecimal number(String value) {
        return new BigDecimal(value.replace(",", "").replace('−', '-')).stripTrailingZeros();
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC);
    }
}
