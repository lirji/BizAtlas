package bizatlas.formula;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.function.Function;

import bizatlas.contract.error.ErrorCode;
import bizatlas.contract.error.ValidationException;
import tools.jackson.databind.JsonNode;

/** 发行公式的纯十进制运算。自然语言识别和知识授权留给调用方。 */
public final class FormulaExpression {
    private static final int MAX_DEPTH = 16;

    private FormulaExpression() {}

    /** 解释发行登记的二元表达式，调用方须对输入值和单位做业务校验。 */
    public static Value evaluate(JsonNode expression, Function<String, BigDecimal> fields) {
        return evaluate(expression, fields, 0);
    }

    private static Value evaluate(JsonNode expression, Function<String, BigDecimal> fields, int depth) {
        if (expression == null || depth > MAX_DEPTH) {
            throw new ValidationException(FormulaError.INVALID_EXPRESSION);
        }
        if (expression.isNumber()) {
            var value = expression.decimalValue();
            return new Value(value, value.toPlainString());
        }
        if (expression.isTextual()) {
            var value = fields.apply(expression.asText());
            return new Value(value, value.toPlainString());
        }
        var args = expression.path("args");
        if (!args.isArray() || args.size() != 2) {
            throw new ValidationException(FormulaError.OPERAND_COUNT_INVALID);
        }
        var left = evaluate(args.get(0), fields, depth + 1);
        var right = evaluate(args.get(1), fields, depth + 1);
        String a = left.expression();
        String b = right.expression();
        return switch (Operator.valueOf(expression.path("op").asText())) {
            case ADD -> new Value(left.value().add(right.value()), "(" + a + " + " + b + ")");
            case SUBTRACT -> new Value(left.value().subtract(right.value()), "(" + a + " − " + b + ")");
            case MULTIPLY -> new Value(left.value().multiply(right.value()), "(" + a + " × " + b + ")");
            case DIVIDE -> new Value(left.value().divide(right.value(), MathContext.DECIMAL128), "(" + a + " ÷ " + b + ")");
            case PERCENT -> new Value(left.value().scaleByPowerOfTen(2).divide(right.value(), MathContext.DECIMAL128), a + " ÷ " + b);
        };
    }

    public record Value(BigDecimal value, String expression) {}
    private enum Operator { ADD, SUBTRACT, MULTIPLY, DIVIDE, PERCENT }

    private enum FormulaError implements ErrorCode {
        INVALID_EXPRESSION("FORMULA_EXPRESSION_INVALID", "公式表达式无效"),
        OPERAND_COUNT_INVALID("FORMULA_OPERAND_COUNT_INVALID", "发行公式需要两个操作数");

        private final String code;
        private final String message;

        FormulaError(String code, String message) {
            this.code = code;
            this.message = message;
        }

        @Override public String code() { return code; }
        @Override public String message() { return message; }
        @Override public FailureCategory category() { return FailureCategory.VALIDATION; }
    }
}
