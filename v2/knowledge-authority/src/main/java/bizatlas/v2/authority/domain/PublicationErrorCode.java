package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ErrorCode;

/** 当前模块异常的稳定编码、默认提示和分类。 */
public enum PublicationErrorCode implements ErrorCode {
    INVALID_WITHDRAWAL("PUBLICATION_INVALID_WITHDRAWAL", "撤回需要审核单、命令键及有效理由", FailureCategory.VALIDATION),
    INVALID_DECISION("PUBLICATION_INVALID_DECISION", "审核需要审核单、命令键、决定及有效理由", FailureCategory.VALIDATION),
    INVALID_RELEASE("PUBLICATION_INVALID_RELEASE", "发布需要审核单、命令键及有效理由", FailureCategory.VALIDATION),
    INVALID_SUBMISSION("PUBLICATION_INVALID_SUBMISSION", "送审需要精确草稿、修订和预览插图集合", FailureCategory.VALIDATION),
    INVALID_BATCH("PUBLICATION_INVALID_BATCH", "批次需提供受支持的清单、精确发行和有效摘要", FailureCategory.VALIDATION),
    INVALID_BATCH_REVIEW_CONFIGURATION("PUBLICATION_INVALID_BATCH_REVIEW_CONFIGURATION", "探索批次个人模式需要配置有效的本人自然人标识", FailureCategory.INTERNAL),
    WITHDRAWAL_RECEIPT_INCOMPLETE("PUBLICATION_WITHDRAWAL_RECEIPT_INCOMPLETE", "未能保存完整的治理撤回回执", FailureCategory.INTERNAL),
    DECISION_RECEIPT_INCOMPLETE("PUBLICATION_DECISION_RECEIPT_INCOMPLETE", "未能保存完整的审核决定回执", FailureCategory.INTERNAL),
    PRODUCTION_ENDPOINT_INVALID("PUBLICATION_PRODUCTION_ENDPOINT_INVALID", "生产送审演练要求明确的回环生产服务地址", FailureCategory.VALIDATION),
    FORBIDDEN("PUBLICATION_FORBIDDEN", "当前身份没有治理操作权限", FailureCategory.AUTHORIZATION),
    MISSING("PUBLICATION_NOT_FOUND", "找不到指定审核单或精确来源", FailureCategory.NOT_FOUND),
    CONFLICT("PUBLICATION_STATE_CONFLICT", "治理命令与当前审核或发布状态冲突", FailureCategory.CONFLICT),
    INVALID_CONTENT("PUBLICATION_CONTENT_INVALID", "待发布内容不完整", FailureCategory.BUSINESS),
    REVIEW_ASSETS("PUBLICATION_REVIEW_ASSETS", "审核需要独立核验素材", FailureCategory.BUSINESS),
    FORMAL_EVIDENCE_REQUIRED("PUBLICATION_FORMAL_EVIDENCE_REQUIRED", "正式发行需要有效的独立复核和已核验来源", FailureCategory.BUSINESS),
    INCOMPLETE("PUBLICATION_SNAPSHOT_INCOMPLETE", "送审快照不完整", FailureCategory.BUSINESS),
    UNAVAILABLE("PUBLICATION_DEPENDENCY_UNAVAILABLE", "治理依赖暂不可用", FailureCategory.DEPENDENCY);

    private final String code;
    private final String message;
    private final FailureCategory category;

    PublicationErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
