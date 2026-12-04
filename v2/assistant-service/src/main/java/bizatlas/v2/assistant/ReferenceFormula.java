package bizatlas.v2.assistant;

import bizatlas.contract.error.ValidationException;

import bizatlas.contract.error.InfrastructureException;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import bizatlas.formula.FormulaExpression;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 从精确知识发行读取公式，以结构化事实和共同运算器完成校验与复算。 */
final class ReferenceFormula {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).build();
    private static final BigDecimal MAX_INPUT = new BigDecimal("999999999999.999999");
    private static final int INPUT_BYTES = 8192;

    private ReferenceFormula() {}

    /** 解析数值请求、取证及计算都不需要模型。 */
    static void calculate(String sequence, String id, String version, String label) throws Exception {
        var data = JSON.readTree(ReferenceAssistant.boundedUtf8(System.in, INPUT_BYTES));
        System.out.println(JSON.writeValueAsString(compute(sequence, id, version, label, data)));
    }

    /** 有界的发行计算同时供命令和 MCP 工具使用。 */
    static Receipt compute(String sequence, String id, String version, String label, JsonNode data) throws Exception {
        return compute(sequence, id, version, label, data, System.getenv("BIZATLAS_V2_AI_FORMULA_BEARER"));
    }

    /** HTTP 参数限制字节数，重复键和尾部额外输入都被拒绝。 */
    static Command readCommand(InputStream source) throws IOException {
        var input = JSON.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readTree(ReferenceAssistant.boundedUtf8(source, INPUT_BYTES));
        if (input == null || !input.isObject() || input.size() != 2
                || !input.path("label").isTextual() || !input.path("facts").isObject()) {
            throw new ValidationException(AssistantErrorCode.FORMULA_INPUT_INVALID);
        }
        return new Command(input.path("label").asText(), input.path("facts"));
    }

    /** 本机交互使用当前请求经过校验的 JWT 向精确权威取证。 */
    static Receipt compute(String sequence, String id, String version, String label, JsonNode data, String token)
            throws IOException, InterruptedException {
        validateInput(sequence, id, version, label, data);
        if (token == null || token.isBlank()) {
            throw new ValidationException(AssistantErrorCode.FORMULA_TOKEN_REQUIRED);
        }
        try (var client = ReferenceAssistant.transport()) {
            var receipt = definition(sequence, id, version, token, client);
            var result = evaluate(receipt.path("definition"), label, data);
            return new Receipt(receipt.path("reference"), label, result);
        }
    }

    /** 只检查精确引用和输入容量，批次可在请求权威数据前拒绝无效公式参数。 */
    static void validateInput(String sequence, String id, String version, String label, JsonNode data) {
        if (!validReference(sequence, id, version, label)) {
            throw new ValidationException(AssistantErrorCode.FORMULA_REFERENCE_REQUIRED);
        }
        if (data == null || !data.isObject() || data.size() > 32) {
            throw new ValidationException(AssistantErrorCode.FORMULA_INPUT_LIMIT);
        }
    }

    /** 历史复算沿原公式入口确认当前用途许可，无需再次读取或计算用户输入。 */
    static boolean stillVisible(String sequence, String id, String version, String label, String token, HttpClient client)
            throws IOException, InterruptedException {
        if (!validReference(sequence, id, version, label)) return false;
        return definition(sequence, id, version, token, client).path("definition").path("formulas").valueStream()
                .anyMatch(item -> label.equals(item.path("label").asString("")));
    }

    private static boolean validReference(String sequence, String id, String version, String label) {
        return ReferenceAssistant.validExactNumber(sequence) && ReferenceAssistant.validExactNumber(version)
                && id != null && id.length() <= 191 && id.matches("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+")
                && label != null && !label.isBlank() && label.length() <= 128;
    }

    private static JsonNode definition(String sequence, String id, String version, String token, HttpClient client)
            throws IOException, InterruptedException {
        var authority = ReferenceAssistant.localOrigin("BIZATLAS_V2_AUTHORITY_ORIGIN", "http://127.0.0.1:18814");
        var uri = authority.resolve("/api/v2/knowledge/reference/releases/" + sequence + "/calculations/" + id + "/" + version);
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(6)).header("Authorization", "Bearer " + token).GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var input = response.body()) {
            if (response.statusCode() != 200) {
                throw new FormulaUnavailable(response.statusCode());
            }
            var receipt = JSON.readTree(ReferenceAssistant.boundedUtf8(input, 128 * 1024));
            var reference = receipt.path("reference");
            if (reference.path("sequence").asLong() != Long.parseLong(sequence)
                    || reference.path("version").asLong() != Long.parseLong(version)
                    || !id.equals(reference.path("knowledgeId").asString("")) || !receipt.path("definition").isObject()) {
                throw new InfrastructureException(AssistantErrorCode.FORMULA_RECEIPT_MISMATCH);
            }
            return receipt;
        }
    }

    private static Result evaluate(JsonNode definition, String label, JsonNode data) {
        JsonNode formula = null;
        for (var item : definition.path("formulas")) {
            if (label.equals(item.path("label").asString(""))) {
                formula = item;
                break;
            }
        }
        if (formula == null) {
            throw new ValidationException(AssistantErrorCode.FORMULA_NOT_FOUND);
        }
        var facts = new HashMap<String, Boolean>();
        for (var field : definition.path("facts")) {
            facts.put(field.path("key").asString(), field.path("whole").asBoolean());
        }
        Map<String, BigDecimal> values = new HashMap<>();
        for (var input : data.properties()) {
            var whole = facts.get(input.getKey());
            if (whole == null || !input.getValue().isNumber()) {
                throw new ValidationException(AssistantErrorCode.FORMULA_FIELD_INVALID);
            }
            var value = input.getValue().decimalValue().stripTrailingZeros();
            if (value.signum() < 0 || value.compareTo(MAX_INPUT) > 0 || value.scale() > 6 || whole && value.scale() > 0) {
                throw new ValidationException(AssistantErrorCode.FORMULA_INPUT_RANGE);
            }
            values.put(input.getKey(), value);
        }
        List<String> conditions = definition.path("conditions").valueStream().filter(JsonNode::isTextual).map(JsonNode::asText).toList();
        String unit = formula.path("unit").asString("");
        try {
            for (var comparison : formula.path("lessThanOrEqual")) {
                var lower = comparison.get(0).asString();
                var upper = comparison.get(1).asString();
                if (required(values, lower).compareTo(required(values, upper)) > 0) {
                    return new Result(Status.INCONSISTENT_INPUT, null, null, unit, conditions, List.of(lower, upper));
                }
            }
            var amount = FormulaExpression.evaluate(formula.path("expression"), field -> required(values, field));
            var min = formula.path("minimum");
            var max = formula.path("maximum");
            if (min.isNumber() && amount.value().compareTo(min.decimalValue()) < 0
                    || max.isNumber() && amount.value().compareTo(max.decimalValue()) > 0) {
                return new Result(Status.OUT_OF_RANGE, null, amount.expression(), unit, conditions, List.of());
            }
            int scale = formula.path("scale").asInt();
            if (scale < 0 || scale > 6) {
                throw new ValidationException(AssistantErrorCode.FORMULA_OUTPUT_RANGE);
            }
            return new Result(Status.CALCULATED, amount.value().setScale(scale, RoundingMode.HALF_UP).stripTrailingZeros(),
                    amount.expression(), unit, conditions, List.of());
        } catch (MissingInput missing) {
            return new Result(Status.MISSING_INPUT, null, null, unit, conditions, List.of(missing.field));
        } catch (ArithmeticException zero) {
            return new Result(Status.ZERO_DENOMINATOR, null, null, unit, conditions, List.of());
        }
    }

    private static BigDecimal required(Map<String, BigDecimal> values, String field) {
        var number = values.get(field);
        if (number == null) {
            throw new MissingInput(field);
        }
        return number;
    }

    private static final class MissingInput extends RuntimeException {
        private final String field;

        private MissingInput(String field) {
            this.field = field;
        }
    }

    static final class FormulaUnavailable extends IOException {
        final int status;

        FormulaUnavailable(int status) {
            super("无法取得授权公式，HTTP " + status);
            this.status = status;
        }
    }

    record Command(String label, JsonNode facts) {}
    enum Status { CALCULATED, MISSING_INPUT, INCONSISTENT_INPUT, ZERO_DENOMINATOR, OUT_OF_RANGE }
    record Result(Status status, BigDecimal value, String expression, String unit, List<String> conditionsToConfirm,
                  List<String> affectedFields) {}
    record Receipt(JsonNode reference, String label, Result calculation) {}
}
