package bizatlas.v2.production.application;

import bizatlas.contract.error.ErrorCode;

/** 导入请求级错误。逐项结果独立保留在回执中。 */
public enum ImportErrorCode implements ErrorCode {
    SIZE("IMPORT_PRODUCTION_SIZE", "交换文件须为 1 到 512 KiB", FailureCategory.VALIDATION),
    UTF8("IMPORT_PRODUCTION_UTF8", "请使用无 BOM 的 UTF-8 文件", FailureCategory.VALIDATION),
    MARKDOWN_FENCE("IMPORT_PRODUCTION_MARKDOWN_FENCE", "Markdown 必须包含一份 JSON 交换围栏", FailureCategory.VALIDATION),
    JSON("IMPORT_PRODUCTION_JSON", "交换文件的 JSON 无法读取", FailureCategory.VALIDATION),
    ENVELOPE("IMPORT_PRODUCTION_ENVELOPE", "交换批次标识、修订或字段无效", FailureCategory.VALIDATION),
    SCHEMA("UNSUPPORTED_SCHEMA", "交换文件使用了暂未支持的协议版本", FailureCategory.VALIDATION),
    COMMAND("IMPORT_PRODUCTION_COMMAND", "导入命令标识无效", FailureCategory.VALIDATION),
    SELECTION("IMPORT_PRODUCTION_SELECTION", "请选择当前预览中可导入的条目", FailureCategory.VALIDATION),
    TAXONOMY("IMPORT_PRODUCTION_TAXONOMY", "交换文件的词表与当前发行不一致", FailureCategory.VALIDATION),
    CONFLICT("IMPORT_PRODUCTION_PREVIEW_CONFLICT", "批次内容、预览或选择有冲突，请重新核对回执", FailureCategory.CONFLICT),
    FORBIDDEN("IMPORT_FORBIDDEN", "当前身份不能处理此空间的导入", FailureCategory.AUTHORIZATION),
    MISSING("IMPORT_NOT_FOUND", "导入回执不存在", FailureCategory.NOT_FOUND),
    UNAVAILABLE("IMPORT_UNAVAILABLE", "导入服务暂时不可用，请查询回执后重试", FailureCategory.DEPENDENCY);

    private final String code;
    private final String message;
    private final FailureCategory category;

    ImportErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
