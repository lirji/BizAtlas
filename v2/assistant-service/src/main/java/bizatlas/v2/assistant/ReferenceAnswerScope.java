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
    private static final Pattern DETAIL_REQUEST = Pattern.compile(
            "(?:给出|告诉我|查出|查明|核定|计算|列出|确定)[^，,。！？；\\n]{0,112}"
                    + "(?:上限|额度|金额|审批人|经办人|批准人|实际|流水号|条文|编号|罚款|罚金|赔偿|余额|到期日)");
    private static final Pattern GENERAL_GUIDANCE = Pattern.compile(
            "(?:通常|一般|通用|示例|假设值|模拟值)[^。！？；\\n]{0,16}(?:怎么|如何|步骤|方法|流程|原则|示例|推演)");
    private static final Pattern RECORD_AMOUNT_QUESTION = Pattern.compile(
            "(?:实际退款|退款额|退款金额|应退款|已退|已到账|到账额|到账金额)[^，,。！？；\\n]{0,12}(?:多少|几元|确定了吗)");

    private ReferenceAnswerScope() {}

    /** 只有同时命中缺原件、可识别记录及具体事实请求才拦截，保留一般流程和可复算构拟案例。 */
    static MissingEvidence missingNamedSource(String question) {
        return IDENTIFIED_MATERIAL.matcher(question).find() && requestsDetails(question) && declaresMissing(question)
                ? MissingEvidence.forNamedSource() : null;
    }

    /** 知识发行不含业务单据流水。问题里声称材料已提供，仍不能从知识卡推断点名单据的实际事实。 */
    static MissingEvidence missingBusinessRecord(String question) {
        var named = missingNamedSource(question);
        if (named != null) return named;
        return IDENTIFIED_RECORD.matcher(question).find()
                && (requestsDetails(question) || RECORD_AMOUNT_QUESTION.matcher(question).find() && !GENERAL_GUIDANCE.matcher(question).find())
                ? MissingEvidence.forBusinessRecord() : null;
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

        private static MissingEvidence forNamedSource() {
            return new MissingEvidence(MissingCode.NAMED_SOURCE_NOT_PROVIDED,
                    "请提供可授权查阅的原始凭据或条款、有效版本及适用范围，再核定具体结果。");
        }

        private static MissingEvidence forBusinessRecord() {
            return new MissingEvidence(MissingCode.BUSINESS_RECORD_NOT_VERIFIED,
                    "当前知识资料无法确认该业务单据的实际结果。请通过有权访问的原单或渠道回执核对。");
        }
    }
}
