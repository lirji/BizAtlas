package bizatlas.assistant;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

import bizatlas.assistant.BusinessAssistant.Finding;
import bizatlas.assistant.BusinessAssistant.Kind;

/** 依据当期发行的公式与取值模板复算；题目含义不确定时保留缺口。 */
final class BusinessCalculations {
    private static final String VALUE = "{value}";
    private static final String NUMBER = "(?<![0-9.])(-?[0-9]{1,12}(?:\\.[0-9]{1,6})?)(?![0-9.])";
    private static final int LIMIT = 4;

    record Evidence(String reference, JsonNode definition) {}
    private record Fact(String label, BigDecimal value, boolean conflicting, boolean invalid) {}
    private record Amount(BigDecimal value, String expression) {}
    private enum Operator { ADD, SUBTRACT, MULTIPLY, DIVIDE, PERCENT }

    private BusinessCalculations() {}

    /** 只计算显式命中的指标。多个不同取值、缺值和除零分别指出原因。 */
    static List<Finding> calculate(List<Evidence> evidence, String question) {
        String text = normalize(question);
        var results = new ArrayList<Finding>();
        var seen = new LinkedHashSet<String>();
        for (var item : evidence) {
            var facts = facts(item.definition().path("facts"), text);
            String conditions = conditionText(item.definition().path("conditions"));
            for (var formula : item.definition().path("formulas")) {
                if (results.size() == LIMIT) return List.copyOf(results);
                String label = formula.path("label").asText();
                if (matches(formula, text) && seen.add(label)) {
                    results.add(resolve(item.reference(), formula, label, facts, conditions));
                    conditions = "";
                }
            }
        }
        return List.copyOf(results);
    }

    private static boolean matches(JsonNode formula, String question) {
        for (var signal : formula.path("signals")) {
            if (!signal.asText().isBlank() && question.contains(normalize(signal.asText()))) return true;
        }
        return false;
    }

    private static String conditionText(JsonNode conditions) {
        var notes = new ArrayList<String>();
        for (var condition : conditions) if (condition.isTextual()) notes.add(condition.asText());
        return notes.isEmpty() ? "" : "适用条件。" + String.join("。", notes);
    }

    private static Map<String, Fact> facts(JsonNode fields, String question) {
        var facts = new LinkedHashMap<String, Fact>();
        for (var field : fields) {
            var values = new LinkedHashSet<BigDecimal>();
            boolean invalid = false;
            for (var entry : field.path("templates")) {
                String template = normalize(entry.asText());
                int marker = template.indexOf(VALUE);
                if (marker < 0) continue;
                String pattern = Pattern.quote(template.substring(0, marker)) + NUMBER
                        + Pattern.quote(template.substring(marker + VALUE.length()));
                var matcher = Pattern.compile(pattern).matcher(question);
                while (matcher.find()) {
                    var value = new BigDecimal(matcher.group(1)).stripTrailingZeros();
                    if (value.signum() >= 0 && (!field.path("whole").asBoolean() || value.scale() <= 0)) {
                        values.add(value);
                    } else {
                        invalid = true;
                    }
                }
            }
            facts.put(field.path("key").asText(), new Fact(field.path("label").asText(),
                    values.size() == 1 ? values.getFirst() : null, values.size() > 1, invalid));
        }
        return facts;
    }

    private static Finding resolve(String reference, JsonNode formula, String label, Map<String, Fact> facts, String conditions) {
        var cited = List.of(reference);
        var missing = new LinkedHashSet<String>();
        var conflicts = new LinkedHashSet<String>();
        var invalid = new LinkedHashSet<String>();
        var expression = formula.path("expression");
        checkInputs(expression, facts, missing, conflicts, invalid);
        var prerequisites = new ArrayList<String>();
        if (!missing.isEmpty()) prerequisites.add("需明确" + String.join("、", missing));
        if (!conflicts.isEmpty()) prerequisites.add("需核对" + String.join("、", conflicts) + "的多个取值");
        if (!invalid.isEmpty()) prerequisites.add("需核对" + String.join("、", invalid) + "的数值范围或精度");
        if (!prerequisites.isEmpty()) {
            return new Finding(Kind.TO_VERIFY, label + "暂无法复算。" + String.join("。", prerequisites) + "。", cited);
        }
        // 先检查原始凭证之间的不变量，避免一笔错误被其他正值抵消后给出貌似有效的总数。
        for (var comparison : formula.path("lessThanOrEqual")) {
            var lower = facts.get(comparison.get(0).asText());
            var upper = facts.get(comparison.get(1).asText());
            if (lower.value().compareTo(upper.value()) > 0) {
                return new Finding(Kind.TO_VERIFY, label + "暂无法复算。" + lower.label() + "超过" + upper.label()
                        + "，需核对同一范围的原凭证。" + conditions, cited);
            }
        }
        try {
            var amount = evaluate(expression, facts);
            var lower = formula.path("minimum");
            var upper = formula.path("maximum");
            if (lower.isNumber() && amount.value().compareTo(lower.decimalValue()) < 0
                    || upper.isNumber() && amount.value().compareTo(upper.decimalValue()) > 0) {
                return new Finding(Kind.TO_VERIFY, label + "的算式超出定义范围。需核对原凭证和输入口径。" + conditions, cited);
            }
            var value = amount.value().setScale(formula.path("scale").asInt(), RoundingMode.HALF_UP).stripTrailingZeros();
            String prefix = amount.expression().equals(value.toPlainString()) ? "" : amount.expression() + " = ";
            return new Finding(Kind.COMBINATION, label + " " + prefix + value.toPlainString()
                    + formula.path("unit").asText() + "。" + conditions, cited);
        } catch (ArithmeticException zero) {
            return new Finding(Kind.TO_VERIFY, label + "暂无法复算。分母为零，需核对统计范围。", cited);
        }
    }

    private static void checkInputs(JsonNode expression, Map<String, Fact> facts,
                                    LinkedHashSet<String> missing, LinkedHashSet<String> conflicts,
                                    LinkedHashSet<String> invalid) {
        if (expression.isNumber()) return;
        if (!expression.isTextual()) {
            for (var item : expression.path("args")) checkInputs(item, facts, missing, conflicts, invalid);
            return;
        }
        var fact = facts.get(expression.asText());
        if (fact == null) missing.add("公式对应的知识字段");
        else if (fact.conflicting()) conflicts.add(fact.label());
        else if (fact.invalid()) invalid.add(fact.label());
        else if (fact.value() == null) missing.add(fact.label());
    }

    private static Amount evaluate(JsonNode expression, Map<String, Fact> facts) {
        if (expression.isNumber()) {
            var constant = expression.decimalValue();
            return new Amount(constant, constant.toPlainString());
        }
        if (expression.isTextual()) {
            var value = facts.get(expression.asText()).value();
            return new Amount(value, value.toPlainString());
        }
        var args = expression.path("args");
        var left = evaluate(args.get(0), facts);
        var right = evaluate(args.get(1), facts);
        String a = left.expression();
        String b = right.expression();
        return switch (Operator.valueOf(expression.path("op").asText())) {
            case ADD -> new Amount(left.value().add(right.value()), "(" + a + " + " + b + ")");
            case SUBTRACT -> new Amount(left.value().subtract(right.value()), "(" + a + " − " + b + ")");
            case MULTIPLY -> new Amount(left.value().multiply(right.value()), "(" + a + " × " + b + ")");
            case DIVIDE -> new Amount(left.value().divide(right.value(), MathContext.DECIMAL128), "(" + a + " ÷ " + b + ")");
            case PERCENT -> new Amount(left.value().scaleByPowerOfTen(2).divide(right.value(), MathContext.DECIMAL128), a + " ÷ " + b);
        };
    }

    private static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }
}
