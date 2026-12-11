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
    private static final Pattern DETAIL_REQUEST = Pattern.compile(
            "(?:给出|告诉我|查出|查明|核定|计算|列出|确定)[^，,。！？；\\n]{0,112}"
                    + "(?:上限|额度|金额|审批人|经办人|批准人|实际|流水号|条文|编号|罚款|罚金|赔偿|余额|到期日)");
    private static final Pattern GENERAL_GUIDANCE = Pattern.compile(
            "(?:通常|一般|通用|示例|假设值|模拟值)[^。！？；\\n]{0,16}(?:怎么|如何|步骤|方法|流程|原则|示例|推演)");

    private ReferenceAnswerScope() {}

    /** 只有同时命中缺原件、可识别记录及具体事实请求才拦截，保留一般流程和可复算构拟案例。 */
    static MissingEvidence missingNamedSource(String question) {
        return IDENTIFIED_MATERIAL.matcher(question).find() && requestsDetails(question) && declaresMissing(question)
                ? MissingEvidence.forNamedSource() : null;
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
        NAMED_SOURCE_NOT_PROVIDED("NAMED_SOURCE_NOT_PROVIDED");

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
        private static MissingEvidence forNamedSource() {
            return new MissingEvidence(MissingCode.NAMED_SOURCE_NOT_PROVIDED,
                    "请提供可授权查阅的原始凭据或条款、有效版本及适用范围，再核定具体结果。");
        }
    }
}
