package bizatlas.v2.production.application;

import bizatlas.contract.error.ErrorCode;

/** 任务编辑、回执和权威核验的稳定失败语义。 */
public enum ContentTaskErrorCode implements ErrorCode {
    INVALID("PRODUCTION_TASK_INVALID", "请检查任务及所填字段", FailureCategory.VALIDATION),
    CLASSIFICATION("PRODUCTION_TASK_CLASSIFICATION", "分类与任务要求不符", FailureCategory.VALIDATION),
    FORBIDDEN("PRODUCTION_TASK_FORBIDDEN", "当前身份不能处理这项任务", FailureCategory.AUTHORIZATION),
    MISSING("PRODUCTION_TASK_MISSING", "在当前范围内未找到任务或交付引用", FailureCategory.NOT_FOUND),
    CONFLICT("PRODUCTION_TASK_CONFLICT", "任务、命令或草稿修订已发生变化", FailureCategory.CONFLICT),
    MATERIAL_PERMISSION("PRODUCTION_TASK_MATERIAL_PERMISSION", "请确认本次材料获准由本机模型处理", FailureCategory.VALIDATION),
    MATERIAL_SIZE("PRODUCTION_TASK_MATERIAL_SIZE", "本次材料与原会话线索合计过长，请精简本次材料", FailureCategory.VALIDATION),
    MODEL_CONFIGURATION("PRODUCTION_TASK_MODEL_CONFIGURATION", "起草模型须使用已登记的本机型号和回环地址", FailureCategory.VALIDATION),
    MODEL_CAPACITY("PRODUCTION_TASK_MODEL_CAPACITY", "本机模型正在处理另一份草稿，请稍后重试", FailureCategory.CAPACITY),
    MODEL_DISABLED("PRODUCTION_TASK_MODEL_DISABLED", "当前环境尚未启用本机起草", FailureCategory.DEPENDENCY),
    MODEL_UNAVAILABLE("PRODUCTION_TASK_MODEL_UNAVAILABLE", "本机模型暂时不可用，请重试原操作", FailureCategory.DEPENDENCY),
    MODEL_OUTPUT("PRODUCTION_TASK_MODEL_OUTPUT", "模型未生成可保存的完整草稿，请调整材料后重试", FailureCategory.DEPENDENCY),
    SOURCE_CONFIGURATION("PRODUCTION_TASK_SOURCE_CONFIGURATION", "助手来源须使用受控回环地址", FailureCategory.VALIDATION),
    SOURCE_MISSING("PRODUCTION_TASK_SOURCE_MISSING", "本账号没有可采用的已保存缺口或证据不足回合", FailureCategory.NOT_FOUND),
    SOURCE_CHANGED("PRODUCTION_TASK_SOURCE_CHANGED", "原回合或其来源权限已改变，请重新核对任务", FailureCategory.CONFLICT),
    SOURCE_UNAVAILABLE("PRODUCTION_TASK_SOURCE_UNAVAILABLE", "助手来源暂不可用，请重试原操作", FailureCategory.DEPENDENCY),
    UNAVAILABLE("PRODUCTION_TASK_UNAVAILABLE", "任务服务暂时不可用，请读取现有记录后重试", FailureCategory.DEPENDENCY);

    private final String code;
    private final String message;
    private final FailureCategory category;

    ContentTaskErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
