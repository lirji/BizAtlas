package bizatlas.v2.resources;

import bizatlas.contract.error.ErrorCode;

/** 当前模块异常的稳定编码、默认提示和分类。 */
enum ResourceErrorCode implements ErrorCode {
    STORAGE_TYPE_INVALID("RESOURCE_STORAGE_TYPE_INVALID", "参考素材存储类型无效", FailureCategory.VALIDATION),
    STORAGE_CONFIGURATION_MISSING("RESOURCE_STORAGE_CONFIGURATION_MISSING", "缺少参考存储配置 %s", FailureCategory.VALIDATION),
    OBJECT_STORE_NOT_ISOLATED("RESOURCE_OBJECT_STORE_NOT_ISOLATED", "本地演练需要回环对象网关和 BizAtlas 专用桶", FailureCategory.VALIDATION),
    OBJECT_WRITE_FAILED("RESOURCE_OBJECT_WRITE_FAILED", "参考素材写入失败", FailureCategory.DEPENDENCY),
    OBJECT_METADATA_MISMATCH("RESOURCE_OBJECT_METADATA_MISMATCH", "参考素材元数据与请求不符", FailureCategory.DEPENDENCY),
    OBJECT_READ_FAILED("RESOURCE_OBJECT_READ_FAILED", "参考素材读取失败", FailureCategory.DEPENDENCY),
    MANIFEST_DIGEST_MISMATCH("RESOURCE_MANIFEST_DIGEST_MISMATCH", "登记的素材清单摘要不符", FailureCategory.VALIDATION),
    MANIFEST_ASSETS_INVALID("RESOURCE_MANIFEST_ASSETS_INVALID", "素材清单缺少有效资产", FailureCategory.VALIDATION),
    MANIFEST_COMMAND_INVALID("RESOURCE_MANIFEST_COMMAND_INVALID", "素材批次需要清单及其 SHA-256，备份与回灌还需要内容地址目录", FailureCategory.VALIDATION),
    PRECISE_ASSET_REQUIRED("RESOURCE_PRECISE_ASSET_REQUIRED", "素材请求必须标明精确发行、知识版本及图片", FailureCategory.VALIDATION),
    AUTHORITY_ENDPOINT_INVALID("RESOURCE_AUTHORITY_ENDPOINT_INVALID", "素材授权需要回环知识权威入口", FailureCategory.VALIDATION),
    AUTHORITY_RECEIPT_UNAVAILABLE("RESOURCE_AUTHORITY_RECEIPT_UNAVAILABLE", "素材用途权威回执不可用", FailureCategory.DEPENDENCY),
    AUTHORITY_REFERENCE_MISMATCH("RESOURCE_AUTHORITY_REFERENCE_MISMATCH", "素材权威回执与精确引用不符", FailureCategory.DEPENDENCY),
    PNG_REJECTED("RESOURCE_PNG_REJECTED", "只支持尺寸受限并有 PNG 签名的参考素材", FailureCategory.VALIDATION),
    CONTENT_DIGEST_MISMATCH("RESOURCE_CONTENT_DIGEST_MISMATCH", "参考素材内容摘要不符", FailureCategory.DEPENDENCY),
    ASSET_KEY_INVALID("RESOURCE_ASSET_KEY_INVALID", "素材键必须为以小写十六进制记录的 SHA-256", FailureCategory.VALIDATION);

    private final String code;
    private final String message;
    private final FailureCategory category;

    ResourceErrorCode(String code, String message, FailureCategory category) {
        this.code = code;
        this.message = message;
        this.category = category;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
}
