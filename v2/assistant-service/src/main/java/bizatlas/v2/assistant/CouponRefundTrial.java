package bizatlas.v2.assistant;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import tools.jackson.databind.JsonNode;

/** 基于受权精确规则复算双行人民币构拟订单。试算不读取支付、退款或到账流水。 */
final class CouponRefundTrial {
    static final String REFERENCE = "rule.coupon.line-allocation@1";
    static final String VERSION = "coupon-refund-trial-v1";
    private static final String CNY = "CNY";
    private static final int MINOR_UNIT_SCALE = 2;
    private static final String SCENARIO = "(?:模拟|构拟|假设)";
    private static final String PRICE = "\\s*([0-9]{1,12}(?:\\.[0-9]{1,2})?)\\s*元";
    private static final String SEPARATOR = "\\s*[，,；;。]\\s*";
    private static final String AMOUNTS = PRICE + "\\s*(?:和|与|及|、)" + PRICE;
    private static final String OPTIONAL_FREIGHT = "(?:" + SEPARATOR + "另有运费)?";
    private static final String QUESTION_END = "(?:[，,：:\\s]*(?:成交行如何复算|如何试算(?:退款基数)?|如何复算|退款基数是多少|怎么算"
            + "|实退和到账怎么核对))?[？?。]?$";
    private static final Pattern REQUEST = Pattern.compile("^" + SCENARIO + ".*(?:合格行|合格商品行).*订单券.*(?:退|分摊|复算)");
    private static final Pattern EXPLICIT_INPUT = Pattern.compile("^" + SCENARIO
            + "(?:订单)?(?:有|含)?\\s*(?:两条)?(?:合格行|合格商品行)" + AMOUNTS
            + SEPARATOR + "订单券(?:减免|优惠|抵扣|减)" + PRICE + OPTIONAL_FREIGHT
            + SEPARATOR + "(?:仅|只)退" + PRICE + "\\s*(?:商品(?:行)?|整行|该行)"
            + "(?:时)?" + QUESTION_END);
    private static final Pattern POSITIONAL_INPUT = Pattern.compile("^" + SCENARIO
            + "(?:人民币)?(?:订单)?(?:有|含)?\\s*(?:两条)?(?:合格行|合格商品行)净额(?:分别为|分别是|为|是)?"
            + AMOUNTS + SEPARATOR + "订单券(?:减免|优惠|抵扣|减)?(?:为)?" + PRICE + OPTIONAL_FREIGHT
            + SEPARATOR + "(?:仅|只)?(?:退(?:款)?)?\\s*第([一二12])\\s*(?:行|商品行)\\s*(?:整行(?:退(?:款)?)?|全退)"
            + QUESTION_END);
    private static final List<String> SCOPE = List.of(
            "按平台承担的固定额人民币订单券试算。依据原成交合格行净额占比分摊，目标行净额扣除该行分摊后得到退款基数。",
            "应退额需核对原支付和售后规则，运费按独立规则核对。",
            "实际退款额需核对退款执行回执，到账额需核对收款渠道回执。");
    private static final String INPUT_REQUIRED = "请明确两条合格行净额、人民币订单券优惠和唯一整行退款目标。";
    private static final String REMAINDER_REQUIRED = "存在分摊尾差，需提供原成交分摊或已确认的最小货币单位尾差顺序。";

    private CouponRefundTrial() {}

    /** 非试算问题沿原问答入口。明确的构拟试算始终本地完成，原始数值不向模型发送。 */
    static boolean requested(String question) {
        return REQUEST.matcher(normalize(question)).find();
    }

    /** 给予计算用途且可读取助手原文时才允许披露试算。两种授权在历史回放时也须同时存在。 */
    static boolean authorized(List<String> scopes) {
        return AssistantReadTools.ReadTool.FORMULA.authorized(scopes) && AssistantReadTools.ReadTool.EXACT.authorized(scopes);
    }

    static Trial unavailable(Status status) {
        return new Trial(status, null, List.of(), List.of());
    }

    /** 先确认授权原文同时支持按净额分摊与按原成交行试算。有限摘录若缺任一依据，直接降级。 */
    static boolean supports(JsonNode evidence) {
        String excerpt = evidence.path("excerpt").asText("");
        return excerpt.contains("按每行净额占比拆分订单券") && excerpt.contains("试算退款基数取原成交行");
    }

    /** 仅在固定输入口径下返回可确定的金额，原成交尾差顺序不明时停止计算。 */
    static Trial calculate(String question, JsonNode reference) {
        var input = parse(normalize(question));
        if (input == null) return needsInput(reference, INPUT_REQUIRED);
        var first = input.first();
        var second = input.second();
        var coupon = input.coupon();
        var total = first.add(second);
        if (first.signum() == 0 || second.signum() == 0 || coupon.signum() == 0
                || coupon.compareTo(total) > 0) {
            return needsInput(reference, INPUT_REQUIRED);
        }
        if (coupon.multiply(first).remainder(total.movePointLeft(MINOR_UNIT_SCALE)).signum() != 0) {
            return needsInput(reference, REMAINDER_REQUIRED);
        }
        var firstAllocation = coupon.multiply(first).divide(total, MINOR_UNIT_SCALE, RoundingMode.UNNECESSARY);
        var secondAllocation = coupon.subtract(firstAllocation);
        int line = input.line();
        var refundBase = line == 1 ? first.subtract(firstAllocation) : second.subtract(secondAllocation);
        return new Trial(Status.CALCULATED, reference, List.of(
                Amount.calculated(AmountType.COUPON_ALLOCATION, firstAllocation, 1),
                Amount.calculated(AmountType.COUPON_ALLOCATION, secondAllocation, 2),
                Amount.calculated(AmountType.REFUND_BASE, refundBase, line),
                Amount.unknown(AmountType.REFUND_DUE),
                Amount.unknown(AmountType.ACTUAL_REFUND),
                Amount.unknown(AmountType.CREDITED)), SCOPE);
    }

    /** 等价金额只能由明确的行号区分，禁止从同价商品或重复数字猜退款目标。 */
    private static Input parse(String question) {
        var positional = POSITIONAL_INPUT.matcher(question);
        if (positional.matches()) {
            int line = "一".equals(positional.group(4)) || "1".equals(positional.group(4)) ? 1 : 2;
            return new Input(new BigDecimal(positional.group(1)), new BigDecimal(positional.group(2)),
                    new BigDecimal(positional.group(3)), line);
        }
        var byAmount = EXPLICIT_INPUT.matcher(question);
        if (!byAmount.matches()) return null;
        var first = new BigDecimal(byAmount.group(1));
        var second = new BigDecimal(byAmount.group(2));
        var returning = new BigDecimal(byAmount.group(4));
        boolean isFirst = returning.compareTo(first) == 0;
        boolean isSecond = returning.compareTo(second) == 0;
        return isFirst == isSecond ? null : new Input(first, second, new BigDecimal(byAmount.group(3)), isFirst ? 1 : 2);
    }

    private record Input(BigDecimal first, BigDecimal second, BigDecimal coupon, int line) {}

    private static Trial needsInput(JsonNode reference, String guidance) {
        return new Trial(Status.NEEDS_INPUT, reference, List.of(), List.of(guidance));
    }

    private static String normalize(String question) {
        return Normalizer.normalize(question, Normalizer.Form.NFKC).strip();
    }

    enum Status {
        CALCULATED("CALCULATED"), NEEDS_INPUT("NEEDS_INPUT"), NOT_AUTHORIZED("NOT_AUTHORIZED"), UNAVAILABLE("UNAVAILABLE");
        private final String code;

        Status(String code) { this.code = code; }
        @JsonValue String code() { return code; }
    }

    enum AmountType {
        COUPON_ALLOCATION("COUPON_ALLOCATION"), REFUND_BASE("REFUND_BASE"), REFUND_DUE("REFUND_DUE"),
        ACTUAL_REFUND("ACTUAL_REFUND"), CREDITED("CREDITED");
        private final String code;

        AmountType(String code) { this.code = code; }
        @JsonValue String code() { return code; }
    }

    enum AmountState {
        CALCULATED("CALCULATED"), UNKNOWN("UNKNOWN");
        private final String code;

        AmountState(String code) { this.code = code; }
        @JsonValue String code() { return code; }
    }

    /** 金额的角色、状态和币种是响应契约。未知金额缺省，避免客户端将未知值解释成零。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Amount(AmountType type, AmountState state, String currency, String amount, Integer line) {
        private static Amount calculated(AmountType type, BigDecimal value, int line) {
            return new Amount(type, AmountState.CALCULATED, CNY, value.stripTrailingZeros().toPlainString(), line);
        }

        private static Amount unknown(AmountType type) {
            return new Amount(type, AmountState.UNKNOWN, CNY, null, null);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Trial(Status status, JsonNode reference, List<Amount> amounts, List<String> conditionsToConfirm) {}
}
