package bizatlas.v2.assistant;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/**
 * 只用当前题面做本机条件试算。每个场景均须在同一精确版本已选原句中找到依据。
 * 金额、分量来自用户，不能把知识卡算例、正式公式回执或实际业务状态混入题设结果。
 */
record ScenarioTrial(Kind kind, JsonNode reference, List<String> lines, List<String> conditionsToConfirm) {
    enum Kind { CAMPAIGN_ESTIMATE, RECHECK_LIMIT, INVOICE_REMAINING }

    private static final String COUNT = "(0|[1-9][0-9]{0,8})";
    private static final String MONEY = "((?:0|[1-9][0-9]{0,8})(?:\\.[0-9]{1,2})?)元";
    private static final String BREAK = "[,。;、]";
    private static final Pattern CAMPAIGN = Pattern.compile(
            "(?:两组|(?:活动组|实验组)(?:和|与)对照组)(?:各|分别)随机(?:抽取|抽|选取|选)" + COUNT + "人" + BREAK
            + "(?:活动组|实验组)净(?:订单|成交)?(?:为)?" + COUNT + "单" + BREAK
            + "对照组净(?:订单|成交)?(?:为)?" + COUNT + "单" + BREAK
            + "每(?:新增|增)一单毛贡献(?:为)?" + MONEY + BREAK
            + "(?:活动)?额外(?:支出|投入|成本)(?:为)?" + MONEY
            + "(?:" + BREAK + "(?:如何解释|如何计算|怎么算|请试算|净增和净贡献是多少))?[。?]?");
    private static final Pattern RECHECK = Pattern.compile(
            "(?:车间|本批|同一批|同批)?(?:将|有)?" + COUNT + "件不合格品(?:送|进行)?返工" + BREAK
            + "(?:复检|复验)(?:其中)?(?:(?:合格|通过)" + COUNT + "件|" + COUNT + "件(?:合格|通过))"
            + BREAK + "(?:剩余|其余)?" + COUNT + "件(?:待报废审批|等待报废审批|报废待审)"
            + BREAK + "(?:仓储|仓库)?(?:可以|可|能|最多可|最多能)?(?:释放|放行)多少(?:件)?[。?]?");
    private static final String INVOICE_RULE = "rule.erp.invoice-receipt-remaining";
    private static final String INVOICE_GATE = "按可匹配收货余额和净价容差两条证据判断能否完成。";
    private static final String INVOICE_BALANCE = "可匹配数量等于有效收货量减去已生效匹配量。";
    private static final Set<String> INVOICE_BASIS = Set.of(INVOICE_GATE, INVOICE_BALANCE);
    private static final Pattern INVOICE_REMAINING = Pattern.compile(
            "(?:采购|同一采购(?:订单)?行)有效(?:入库|收货)(?:数量)?(?:为)?" + COUNT + "件" + BREAK
            + "(?:前一张|上一张)发票已(?:生效)?匹配" + COUNT + "件" + BREAK
            + "(?:新|本次)发票(?:数量)?(?:为)?" + COUNT + "件" + BREAK
            + "净价(?:相同|一致|与采购(?:净价)?一致)"
            + "(?:" + BREAK + "(?:应付(?:岗)?如何(?:判断|处理)|请试算))?[。?]?");

    /** 即便分量不闭合或题面有歧义，也不将这些业务数字送给外部模型或远程向量查询。 */
    static boolean localOnly(String question) {
        String text = normalize(question);
        if (!TrialNumbers.containsQuantity(question)) return false;
        return (text.contains("对照组") || text.contains("基线组") || text.contains("实验组"))
                && (text.contains("贡献") || text.contains("额外") || text.contains("净单") || text.contains("收益")
                    || text.contains("订单") || text.contains("净成交") || text.contains("投放"))
                || (text.contains("复检") || text.contains("复验")) && (text.contains("返工") || text.contains("返修") || text.contains("报废"))
                || (text.contains("发票") || text.contains("前票") || text.contains("新票"))
                    && (text.contains("收货") || text.contains("入库") || text.contains("采购行") || text.contains("采购单")
                        || text.contains("已匹配") || text.contains("已生效匹配"));
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).replaceAll("\\s+", "");
    }

    /** 当前调用者同时具备计算与精确阅读用途时，才允许从已核的同卡原句推导，历史使用同样条件复算。 */
    static ScenarioTrial derive(String question, List<String> scopes, JsonNode points) {
        if (question == null || !AssistantReadTools.ReadTool.FORMULA.authorized(scopes)
                || !AssistantReadTools.ReadTool.EXACT.authorized(scopes) || !points.isArray()
                || TrialNumbers.ambiguous(question)) return null;
        String text = normalize(question);
        var experiment = CAMPAIGN.matcher(text);
        if (experiment.matches()) {
            var basis = basis(points, null, "用对照组和成熟实付估计净新增，用活动成本判断可否精算经营贡献。",
                    "在固定相同资格与曝光窗口内按随机用户去重。");
            return basis == null ? null : estimate(experiment, basis);
        }
        var batch = RECHECK.matcher(text);
        if (batch.matches()) {
            var rule = basis(points, null, "隔离余量只被有效裁决消耗，复检通过或批准其他处置才释放。",
                    "生成变更链和报废凭证，仓储回读最终裁决。");
            return rule == null ? null : limit(batch, rule);
        }
        var invoice = INVOICE_REMAINING.matcher(text);
        if (!invoice.matches()) return null;
        var rule = basis(points, INVOICE_RULE, INVOICE_GATE, INVOICE_BALANCE);
        return rule == null ? null : invoiceRemaining(invoice, rule);
    }

    /** 只在完整题型和两条可用原句同时出现时调整排序。输出仍取自权威区间，试算另验权限。 */
    static Set<String> invoicePriority(String question, JsonNode source, List<ReferenceBusinessAnswer.Passage> passages) {
        if (!INVOICE_RULE.equals(source.path("reference").path("knowledgeId").asText(""))
                || question == null || TrialNumbers.ambiguous(question)
                || !INVOICE_REMAINING.matcher(normalize(question)).matches()) return Set.of();
        return passages.stream().map(ReferenceBusinessAnswer.Passage::text).toList().containsAll(INVOICE_BASIS)
                ? INVOICE_BASIS : Set.of();
    }

    private static JsonNode basis(JsonNode points, String knowledgeId, String principle, String check) {
        for (var point : points) {
            if (!matches(point, principle)) continue;
            var reference = point.path("reference");
            var version = reference.path("version");
            var release = reference.path("sequence");
            if (!reference.isObject() || knowledgeId != null && (!knowledgeId.equals(reference.path("knowledgeId").asText(""))
                    || !version.isIntegralNumber() || !version.canConvertToInt() || version.asInt() < 1
                    || !release.isIntegralNumber() || !release.canConvertToLong() || release.asLong() < 1)) continue;
            if (points.valueStream().anyMatch(other ->
                    reference.equals(other.path("reference")) && matches(other, check))) return reference;
        }
        return null;
    }

    private static boolean matches(JsonNode point, String quote) {
        return point.path("sourceLocation").isObject() && quote.equals(point.path("quote").asText(""))
                && quote.equals(point.path("text").asText(""));
    }

    /** 等样本下直接用净单差，避免用展示时已舍入的比率反推数量。 */
    private static ScenarioTrial estimate(Matcher input, JsonNode basis) {
        int people = Integer.parseInt(input.group(1));
        int active = Integer.parseInt(input.group(2));
        int control = Integer.parseInt(input.group(3));
        if (people == 0 || active > people || control > people) return null;
        int gain = active - control;
        var margin = new BigDecimal(input.group(4));
        var cost = new BigDecimal(input.group(5));
        var contribution = margin.multiply(BigDecimal.valueOf(gain)).subtract(cost);
        return new ScenarioTrial(Kind.CAMPAIGN_ESTIMATE, basis, List.of(
                "活动组净订单率 " + active + " ÷ " + people + " ≈ " + percent(active, people)
                        + "%，对照组 " + control + " ÷ " + people + " ≈ " + percent(control, people) + "%。",
                "两组相差约 " + percent(gain, people) + " 个百分点，估计净增 " + gain + " 单。",
                "增量净贡献 " + gain + " × " + margin.toPlainString() + " − " + cost.toPlainString()
                        + " = " + contribution.toPlainString() + " 元。"),
                List.of("两组须同资格、同观察窗口，按随机用户去重并采用同一退款成熟口径。毛贡献须未扣除题中额外支出。",
                        "这是样本点估计，不能据此断言统计显著性。"));
    }

    private static String percent(int count, int people) {
        return BigDecimal.valueOf(count).movePointRight(2).divide(BigDecimal.valueOf(people), 4, RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
    }

    /** 只给同批数量闭合时的上限，不推断审批或库存过账已经发生。 */
    private static ScenarioTrial limit(Matcher input, JsonNode basis) {
        int total = Integer.parseInt(input.group(1));
        int passed = Integer.parseInt(input.group(2) == null ? input.group(3) : input.group(2));
        int pending = Integer.parseInt(input.group(4));
        if (total == 0 || total != passed + pending) return null;
        return new ScenarioTrial(Kind.RECHECK_LIMIT, basis, List.of(
                "同批返工 " + total + " 件。复检合格的 " + passed + " 件须取得有效放行批准，最多可释放 " + passed + " 件。",
                "待报废审批的 " + pending + " 件继续隔离，按最终裁决办理。"),
                List.of("核实同批、分量互斥且无重复放行。分别留存并回读复检放行回执和报废裁决，执行报废后另核报废凭证。",
                        "尚未核实实际放行和仓储过账状态。"));
    }

    /** 入库余额和价差分别复核。题面只试算数量，真实匹配与应付状态仍以权威回执为准。 */
    private static ScenarioTrial invoiceRemaining(Matcher input, JsonNode basis) {
        int received = Integer.parseInt(input.group(1));
        int matched = Integer.parseInt(input.group(2));
        int invoiced = Integer.parseInt(input.group(3));
        if (matched > received || invoiced == 0) return null;
        int remaining = received - matched;
        int difference = invoiced - remaining;
        String quantityCheck = difference > 0
                ? "超出可匹配数量 " + difference + " 件。即使题设净价相同，也不能通过数量校验或自动完成匹配。"
                : "未超出可匹配数量，试算后余额为 " + (-difference) + " 件。";
        String review = difference > 0
                ? "建议保留原采购单、收货凭证、发票、既有匹配记录和数量差异，交有权限的责任岗复核。"
                : "由有权限的责任岗结合实际单据确认是否可匹配。";
        return new ScenarioTrial(Kind.INVOICE_REMAINING, basis, List.of(
                "可匹配净余量 " + received + " − " + matched + " = " + remaining + " 件。",
                "新发票 " + invoiced + " 件，" + quantityCheck),
                List.of("核实有效收货、已生效匹配与新发票归属同一采购行且单位一致，并确认无其他占用或冲回。",
                        "核实币种、净价口径及适用容差。",
                        review, "尚未核实实际审批、匹配或应付过账状态。"));
    }
}
