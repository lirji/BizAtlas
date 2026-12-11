package bizatlas.v2.assistant.tasks;

import bizatlas.contract.error.ErrorCode;
import org.springframework.http.HttpStatus;

/** 任务接续只对外报告稳定原因，授权和依赖异常不包含精确资料或内部地址。 */
enum AssistantTaskErrorCode implements ErrorCode {
    INPUT_INVALID("V2_TASK_INPUT_INVALID", "任务需要有效的编号、精确知识和发行", FailureCategory.VALIDATION, HttpStatus.BAD_REQUEST),
    FORBIDDEN("V2_TASK_FORBIDDEN", "当前无权使用该任务的资料", FailureCategory.AUTHORIZATION, HttpStatus.FORBIDDEN),
    NOT_FOUND("V2_TASK_NOT_FOUND", "当前账号没有此参考任务", FailureCategory.NOT_FOUND, HttpStatus.NOT_FOUND),
    SOURCE_CHANGED("V2_TASK_SOURCE_CHANGED", "参考发行授权已变化，请重新确认资料后建任务", FailureCategory.CONFLICT, HttpStatus.CONFLICT),
    TASK_CONFLICT("V2_TASK_CONFLICT", "任务已变化，请读取当前状态后再操作", FailureCategory.CONFLICT, HttpStatus.CONFLICT),
    ATTEMPTS_EXHAUSTED("V2_TASK_ATTEMPTS_EXHAUSTED", "此步骤已用完执行次数", FailureCategory.CONFLICT, HttpStatus.CONFLICT),
    EVIDENCE_MISSING("V2_TASK_EVIDENCE_MISSING", "没有可用的精确证据或有向关系", FailureCategory.NOT_FOUND, HttpStatus.NOT_FOUND),
    BUSY("V2_TASK_BUSY", "当前任务工具繁忙，请稍后再试", FailureCategory.DEPENDENCY, HttpStatus.SERVICE_UNAVAILABLE),
    UNAVAILABLE("V2_TASK_UNAVAILABLE", "参考任务暂不可用，请稍后再试", FailureCategory.DEPENDENCY, HttpStatus.SERVICE_UNAVAILABLE);

    private final String code;
    private final String message;
    private final FailureCategory category;
    private final HttpStatus status;

    AssistantTaskErrorCode(String code, String message, FailureCategory category, HttpStatus status) {
        this.code = code;
        this.message = message;
        this.category = category;
        this.status = status;
    }

    @Override public String code() { return code; }
    @Override public String message() { return message; }
    @Override public FailureCategory category() { return category; }
    HttpStatus status() { return status; }
}
