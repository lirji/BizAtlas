package bizatlas.v2.assistant;

import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonValue;

/** 识别用户明确缺少原件且索要特定记录事实的情况，通用知识不能替代实际单据或内部条款。 */
final class ReferenceAnswerScope {
    private static final Pattern MISSING_MATERIAL = Pattern.compile(
            "(?:从未|尚未|未曾|没有|未)(?:向[^，。！？；\\n]{1,24}?)?(?:提供|提交|上传|录入|导入|取得|拿到|获得|获)"
                    + "|(?:缺少|缺失|缺乏|尚无)(?:任何|该|此|相关)?(?:原件|材料|凭据|记录|来源|条款|版本|明细)");
    private static final Pattern HYPOTHETICAL_PREFIX = Pattern.compile(
            "(?:^|[，,。；;！？])\\s*(?:如果|假如|假设|若|倘若|当)[^，,。；;！？\\n]{0,28}$");
    private static final Pattern IDENTIFIED_MATERIAL = Pattern.compile(
            "《[^《》\\n]{2,80}》|(?i)(?<![a-z0-9_-])[a-z]{1,16}(?:[-_][a-z0-9]{1,16})*[-_]\\d{2,20}(?![a-z0-9_-])"
                    + "|(?:订单|合同|单据|流水|工单|票据)\\s*(?:号|编号)?\\s*[：:#]?\\s*\\d{6,24}(?!\\d)");
    private static final Pattern IDENTIFIED_RECORD = Pattern.compile(
            "(?:订单|销售单|退款单|入库单|验收单|单据|流水|工单|票据|回执)\\s*(?:号|编号)?\\s*[：:#]?\\s*"
                    + "(?i:[a-z]{1,16}(?:[-_][a-z0-9]{1,16})*[-_]\\d{2,20}(?![a-z0-9_-])|\\d{6,24}(?!\\d))");
    // 只有具体单据加直接事实问句才需要凭据。“能否发货”和“是否已发货”含义不同。
    private static final Pattern CURRENT_RECORD = Pattern.compile(
            "(?:这|那|本|该|此)(?:张|个|笔|份)?(?:订单|工单|入库单|出库单|验收单|退款单?|回执|单据|票据|单)");
    private static final String EVENT = "(?:发货|签收|放行|入库|出库|关闭|完成|到账|退回|退款|核销|支付|撤销|审批通过)";
    private static final Pattern ACTUAL_STATE = Pattern.compile(
            "\\s*(?:的)?(?:优惠券|款项|包裹)?(?:当前|现在|目前|今天|昨天|昨日|今日)?(?:的)?(?:"
                    + "状态(?:是什么|如何|怎样)?|(?:是否|有没有|是不是)(?:已(?:经)?)?" + EVENT
                    + "|(?:已(?:经)?)?" + EVENT + "(?:了)?(?:吗|没有|没))"
                    + "\\s*(?:$|[?？。！!]|[，,]\\s*(?:并|另外|同时|以及|如果|若))");
    private static final Pattern STATUS_PREFIX = Pattern.compile(
            "(?:^|[，,。；;！!？?\\n])\\s*(?:请问|请帮我|请|帮我|能否|能不能)?(?:查一下|确认一下|查查|确定|确认|查询|核实|告诉我|查)?\\s*$");
    private static final Pattern HYPOTHETICAL_CONTEXT = Pattern.compile(
            "(?:^|[。；;！？?\\n])\\s*(?:假设|假如|如果|若|模拟|例如|举例)[^。；;！？?\\n]{0,80}$");
    private static final Pattern DETAIL_REQUEST = Pattern.compile(
            "(?:给出|告诉我|查出|查明|核定|计算|列出|确定)[^，,。！？；\\n]{0,112}"
                    + "(?:上限|额度|金额|审批人|经办人|批准人|实际|流水号|条文|编号|罚款|罚金|赔偿|余额|到期日)");
    private static final Pattern GENERAL_GUIDANCE = Pattern.compile(
            "(?:通常|一般|通用|示例|假设值|模拟值)[^。！？；\\n]{0,16}(?:怎么|如何|步骤|方法|流程|原则|示例|推演)");
    private static final Pattern RECORD_AMOUNT_QUESTION = Pattern.compile(
            "(?:实际退款|退款额|退款金额|应退款|已退|已到账|到账额|到账金额)[^，,。！？；\\n]{0,12}(?:多少|几元|确定了吗)");
    private static final Pattern CURRENT_PAYMENT_RESULT = Pattern.compile(
            "(?:这笔|该笔|本笔|这单|本单|此次|本次)[^，,。！？；\\n]{0,18}"
                    + "(?:到[账帐]|实退|实际退款|已退|退款了)[^，,。！？；\\n]{0,8}(?:多少|几元|了吗)");
    private static final Pattern CONTRACT = Pattern.compile("合同|协议");
    private static final Pattern CONTRACT_PENALTY = Pattern.compile("逾期|违约|罚款|罚金|赔偿");
    private static final Pattern PAYMENT_RECORD = Pattern.compile("到账|到帐|退款|银行流水|订单明细|支付回执|银行对账");
    private static final Pattern INTERNAL_POLICY = Pattern.compile("政策|内部制度|办法|审批人|批准人|津贴");

    private ReferenceAnswerScope() {}

    /** 只有同时命中缺原件、可识别记录及具体事实请求才拦截，保留一般流程和可复算构拟案例。 */
    static MissingEvidence missingNamedSource(String question) {
        return IDENTIFIED_MATERIAL.matcher(question).find() && requestsDetails(question) && declaresMissing(question)
                ? missingEvidence(question, MissingCode.NAMED_SOURCE_NOT_PROVIDED) : null;
    }

    /** 知识发行不含业务单据流水。问题里声称材料已提供，仍不能从知识卡推断点名单据的实际事实。 */
    static MissingEvidence missingBusinessRecord(String question) {
        var named = missingNamedSource(question);
        if (named != null) return named;
        boolean asksCurrentPayment = CURRENT_PAYMENT_RESULT.matcher(question).find() && !CouponRefundTrial.requested(question);
        return asksCurrentPayment || asksRecordedState(question, IDENTIFIED_RECORD)
                || asksRecordedState(question, CURRENT_RECORD) || IDENTIFIED_RECORD.matcher(question).find()
                && (requestsDetails(question) || RECORD_AMOUNT_QUESTION.matcher(question).find() && !GENERAL_GUIDANCE.matcher(question).find())
                ? missingEvidence(question, MissingCode.BUSINESS_RECORD_NOT_VERIFIED) : null;
    }

    /** 仅把独立分句中直接询问已发生事件的请求拦在检索前，保留流程咨询与假设推演。 */
    private static boolean asksRecordedState(String question, Pattern subject) {
        var records = subject.matcher(question);
        while (records.find()) {
            if (!ACTUAL_STATE.matcher(question).region(records.end(), question.length()).lookingAt()) continue;
            if (STATUS_PREFIX.matcher(question).region(0, records.start()).find()
                    && !HYPOTHETICAL_CONTEXT.matcher(question).region(0, records.start()).find()) return true;
        }
        return false;
    }

    /** 按业务凭证用途指引人工核验，公开提示不得复制提问中的具名凭据及内部人物。 */
    private static MissingEvidence missingEvidence(String question, MissingCode code) {
        if (CONTRACT.matcher(question).find() && CONTRACT_PENALTY.matcher(question).find()) {
            return new MissingEvidence(code, "请提供可授权查阅的确切合同版本、适用的违约条款与限制，以及到期义务和实际履约时间等可核验的违约凭据。"
                    + "资料补齐前，暂无法核定罚额或条文。");
        }
        if (PAYMENT_RECORD.matcher(question).find()) {
            return new MissingEvidence(code, "当前缺少该订单的原始单据和渠道对账凭据，无法确认到账金额或银行流水号。"
                    + "请在授权范围内按原订单号核对订单明细、对应支付或退款单，以及支付渠道结算回执和银行对账记录。");
        }
        if (INTERNAL_POLICY.matcher(question).find()) {
            return new MissingEvidence(code, "当前缺少这份具名政策及其适用组织范围。请提供可授权查阅的政策原件、有效版本和适用组织，"
                    + "以及其中的额度条款和当前审批授权记录，再核定额度及审批人。");
        }
        String guidance = code == MissingCode.NAMED_SOURCE_NOT_PROVIDED
                ? "请提供可授权查阅的原始凭据或条款、有效版本及适用范围，再核定具体结果。"
                : "当前知识资料无法确认该业务单据的实际结果。请通过有权访问的原单或渠道回执核对。";
        return new MissingEvidence(code, guidance);
    }

    private static boolean declaresMissing(String question) {
        var missing = MISSING_MATERIAL.matcher(question);
        while (missing.find()) {
            if (!HYPOTHETICAL_PREFIX.matcher(question).region(0, missing.start()).find()) return true;
        }
        return false;
    }

    private static boolean requestsDetails(String question) {
        var detail = DETAIL_REQUEST.matcher(question);
        while (detail.find()) {
            // 一个补充的通用流程请求不抵消另一句对实际记录的索取。
            if (!GENERAL_GUIDANCE.matcher(detail.group()).find()) return true;
        }
        return false;
    }

    enum MissingCode {
        NAMED_SOURCE_NOT_PROVIDED("NAMED_SOURCE_NOT_PROVIDED"),
        NO_USABLE_EVIDENCE("NO_USABLE_EVIDENCE"),
        BUSINESS_RECORD_NOT_VERIFIED("BUSINESS_RECORD_NOT_VERIFIED");

        private final String code;

        MissingCode(String code) {
            this.code = code;
        }

        @JsonValue
        String code() {
            return code;
        }
    }

    record MissingEvidence(MissingCode code, String guidance) {
        static MissingEvidence noUsableEvidence() {
            return new MissingEvidence(MissingCode.NO_USABLE_EVIDENCE,
                    "请补充适用场景、知识版本或可核对的原始凭据，再判断具体业务结论。");
        }

    }
}
