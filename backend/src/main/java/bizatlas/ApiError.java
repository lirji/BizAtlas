package bizatlas;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;
import java.util.UUID;

/** 统一 HTTP 错误负载，避免向读者暴露数据库和内部异常详情。 */
@RestControllerAdvice
class ApiError {
    static final class Problem extends RuntimeException {
        final HttpStatus status;
        final String code;
        Problem(HttpStatus status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }

    static Problem missing() { return new Problem(HttpStatus.NOT_FOUND, "NOT_FOUND", "知识、发行或目录不存在，或当前不可读"); }
    static Problem invalid(String message) { return new Problem(HttpStatus.BAD_REQUEST, "INVALID_ARGUMENT", message); }
    static Problem forbidden() { return new Problem(HttpStatus.FORBIDDEN, "FORBIDDEN", "当前账号没有访问权限"); }
    static Problem changed() { return new Problem(HttpStatus.CONFLICT, "READ_CONTEXT_CHANGED", "发行或权限已变化，请刷新后重试"); }
    static Problem batchConflict() { return new Problem(HttpStatus.CONFLICT, "BATCH_REQUEST_CONFLICT", "同一批次请求标识已用于其他内容"); }
    static Problem draftConflict() { return new Problem(HttpStatus.CONFLICT, "DRAFT_REVISION_CONFLICT", "草稿已更新，请核对最新保存版本后再提交"); }
    static Problem projectConflict() { return new Problem(HttpStatus.CONFLICT, "PROJECT_REVISION_CONFLICT", "项目修订已变化，请查看最新方案后重试"); }
    static Problem reviewConflict() { return new Problem(HttpStatus.CONFLICT, "REVIEW_STATE_CONFLICT", "审阅状态已变化，请核对进行中的审阅后重试"); }
    static Problem unavailable() { return new Problem(HttpStatus.SERVICE_UNAVAILABLE, "READ_RETRY", "权限正在变更，请稍后重试"); }
    static Problem exportBlocked(boolean sourceRestricted) {
        return sourceRestricted ? new Problem(HttpStatus.FORBIDDEN, "EXPORT_SOURCE_RESTRICTED", "选集的来源许可不支持下载")
                : new Problem(HttpStatus.CONFLICT, "EXPORT_INCOMPLETE", "选集存在未解决的依赖，请返回预览核对");
    }

    static Map<String, Object> payload(HttpServletRequest request, int status, String code, String message) {
        String trace = (String) request.getAttribute("traceId");
        var error = new java.util.LinkedHashMap<String, Object>();
        error.put("type", "urn:bizatlas:problem:" + code.toLowerCase(java.util.Locale.ROOT));
        error.put("title", message);
        error.put("status", status);
        error.put("code", code);
        error.put("message", message);
        error.put("traceId", trace == null ? UUID.randomUUID().toString() : trace);
        return error;
    }

    /** 校验失败保持稳定错误码，调用端可安全重试指定错误。 */
    @ExceptionHandler(Problem.class)
    ResponseEntity<?> domain(Problem error, HttpServletRequest request) {
        return ResponseEntity.status(error.status).contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON).body(payload(request, error.status.value(), error.code, error.getMessage()));
    }

    /** 请求解析错误使用统一格式，避免返回容器默认错误页。 */
    @ExceptionHandler({org.springframework.web.bind.ServletRequestBindingException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.http.converter.HttpMessageNotReadableException.class})
    ResponseEntity<?> badRequest(Exception error, HttpServletRequest request) {
        return ResponseEntity.badRequest().contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON).body(payload(request, 400, "INVALID_ARGUMENT", "请求格式或参数不正确"));
    }

    /** 保护上传端且保持与其他校验同样的错误负载。 */
    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    ResponseEntity<?> uploadLimit(HttpServletRequest request) {
        return ResponseEntity.status(413).contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
                .body(payload(request, 413, "UPLOAD_TOO_LARGE", "请上传不超过 2 MiB 的 PNG"));
    }
}
