package bizatlas.publication;

import java.util.Arrays;
import java.util.Locale;
import java.util.ResourceBundle;

import bizatlas.contract.error.ErrorCode;

/** 知识生产用例的校验错误，保留已交付的消息资源键。 */
enum PublicationErrorCode implements ErrorCode {
    DRAFT_REVISION("AUTHORING_DRAFT_REVISION", "draft.revision"),
    DRAFT_BASE("AUTHORING_DRAFT_BASE", "draft.base"),
    DRAFT_CLASSIFICATION("AUTHORING_DRAFT_CLASSIFICATION", "draft.classification"),
    DRAFT_SOURCE_REQUIRED("AUTHORING_DRAFT_SOURCE_REQUIRED", "draft.source-required"),
    DRAFT_SOURCE_URL("AUTHORING_DRAFT_SOURCE_URL", "draft.source-url"),
    DRAFT_IMAGE_COUNT("AUTHORING_DRAFT_IMAGE_COUNT", "draft.image-count"),
    DRAFT_TYPE("AUTHORING_DRAFT_TYPE", "draft.type"),
    DRAFT_INCOMPLETE("AUTHORING_DRAFT_INCOMPLETE", "draft.incomplete"),
    DRAFT_FIELDS("AUTHORING_DRAFT_FIELDS", "draft.fields"),
    DRAFT_LEVEL("AUTHORING_DRAFT_LEVEL", "draft.level"),
    DRAFT_BLOCK_COUNT("AUTHORING_DRAFT_BLOCK_COUNT", "draft.block-count"),
    DRAFT_BLOCK_SHAPE("AUTHORING_DRAFT_BLOCK_SHAPE", "draft.block-shape"),
    DRAFT_BLOCK_SIZE("AUTHORING_DRAFT_BLOCK_SIZE", "draft.block-size"),
    DRAFT_BLOCK_WIDTH("AUTHORING_DRAFT_BLOCK_WIDTH", "draft.block-width"),
    DRAFT_FIELD_LENGTH("AUTHORING_DRAFT_FIELD_LENGTH", "draft.field-length"),
    DRAFT_PNG_SIZE("AUTHORING_DRAFT_PNG_SIZE", "draft.png-size"),
    DRAFT_PNG_EDGE("AUTHORING_DRAFT_PNG_EDGE", "draft.png-edge"),
    DRAFT_PNG_PROCESSED_SIZE("AUTHORING_DRAFT_PNG_PROCESSED_SIZE", "draft.png-processed-size"),
    DRAFT_PNG_DECODE("AUTHORING_DRAFT_PNG_DECODE", "draft.png-decode"),
    REVIEW_SNAPSHOT("AUTHORING_REVIEW_SNAPSHOT", "review.snapshot"),
    REVIEW_REASON("AUTHORING_REVIEW_REASON", "review.reason"),
    REVIEW_INDEPENDENT_LICENSE_REVIEW("AUTHORING_REVIEW_INDEPENDENT_LICENSE_REVIEW", "review.independent-license-review"),
    REVIEW_CLASSIFICATION_CHANGED("AUTHORING_REVIEW_CLASSIFICATION_CHANGED", "review.classification-changed"),
    IMPORT_SIZE("AUTHORING_IMPORT_SIZE", "import.size"),
    IMPORT_UTF8("AUTHORING_IMPORT_UTF8", "import.utf8"),
    IMPORT_SELECTION("AUTHORING_IMPORT_SELECTION", "import.selection"),
    IMPORT_DUPLICATE_SELECTION("AUTHORING_IMPORT_DUPLICATE_SELECTION", "import.duplicate-selection"),
    IMPORT_UNAVAILABLE_SELECTION("AUTHORING_IMPORT_UNAVAILABLE_SELECTION", "import.unavailable-selection"),
    IMPORT_MARKDOWN_FENCE("AUTHORING_IMPORT_MARKDOWN_FENCE", "import.markdown-fence"),
    IMPORT_ENVELOPE("AUTHORING_IMPORT_ENVELOPE", "import.envelope"),
    IMPORT_JSON("AUTHORING_IMPORT_JSON", "import.json"),
    IMPORT_COMMAND("AUTHORING_IMPORT_COMMAND", "import.command"),
    TASK_BATCH_SHAPE("AUTHORING_TASK_BATCH_SHAPE", "task.batch-shape"),
    TASK_BATCH_ITEM("AUTHORING_TASK_BATCH_ITEM", "task.batch-item"),
    TASK_BATCH_TITLE("AUTHORING_TASK_BATCH_TITLE", "task.batch-title"),
    TASK_TASK_TITLE("AUTHORING_TASK_TASK_TITLE", "task.task-title"),
    TASK_CLASSIFICATION("AUTHORING_TASK_CLASSIFICATION", "task.classification"),
    TASK_GENERATION_INPUT("AUTHORING_TASK_GENERATION_INPUT", "task.generation-input"),
    TASK_GENERATION_CLASSIFICATION("AUTHORING_TASK_GENERATION_CLASSIFICATION", "task.generation-classification"),
    TASK_MODEL_REQUIRED("AUTHORING_TASK_MODEL_REQUIRED", "task.model-required"),
    TASK_MODEL_CONSENT("AUTHORING_TASK_MODEL_CONSENT", "task.model-consent"),
    TASK_RECEIPT_EXACT("AUTHORING_TASK_RECEIPT_EXACT", "task.receipt-exact"),
    TASK_RECEIPT_CLASSIFICATION("AUTHORING_TASK_RECEIPT_CLASSIFICATION", "task.receipt-classification"),
    TASK_RECEIPT_MEMBERSHIP("AUTHORING_TASK_RECEIPT_MEMBERSHIP", "task.receipt-membership"),
    TASK_ASSISTANT_GAP("AUTHORING_TASK_ASSISTANT_GAP", "task.assistant-gap");

    private static final ResourceBundle MESSAGES = ResourceBundle.getBundle("bizatlas-publication-problems", Locale.ROOT);
    private final String code;
    private final String key;

    PublicationErrorCode(String code, String key) {
        this.code = code;
        this.key = key;
    }

    @Override public String code() { return code; }
    @Override public String message() { return MESSAGES.getString(key); }
    @Override public FailureCategory category() { return FailureCategory.VALIDATION; }

    /** 共用草稿规则仍用其原校验键，两端各自维护 HTTP 错误契约。 */
    static PublicationErrorCode forDraftRule(String key) {
        return Arrays.stream(values()).filter(error -> error.key.equals(key)).findFirst().orElse(DRAFT_FIELD_LENGTH);
    }
}
