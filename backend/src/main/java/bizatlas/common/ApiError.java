package bizatlas.common;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.UUID;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/** HTTP 和鉴权过滤器共用同一错误负载，避免披露数据库或运行细节。 */
@RestControllerAdvice
public class ApiError {
    private static final ResourceBundle MESSAGES = ResourceBundle.getBundle("bizatlas-problems", Locale.ROOT);

    /** 响应编码和默认文案独立演进。安全过滤器的拒绝沿用原公开代码。 */
    public enum Code implements ErrorCode {
        NOT_FOUND("NOT_FOUND", HttpStatus.NOT_FOUND, "knowledge.not-found"),
        INVALID_ARGUMENT("INVALID_ARGUMENT", HttpStatus.BAD_REQUEST, "request.invalid"),
        INVALID_RESOURCE_ID("INVALID_ARGUMENT", HttpStatus.BAD_REQUEST, "request.invalid-resource-id"),
        FORBIDDEN("FORBIDDEN", HttpStatus.FORBIDDEN, "access.forbidden"),
        ACCESS_DENIED("FORBIDDEN", HttpStatus.FORBIDDEN, "access.request-denied"),
        AUTH_REQUIRED("AUTH_REQUIRED", HttpStatus.UNAUTHORIZED, "access.login-required"),
        CSRF_REQUIRED("CSRF_REQUIRED", HttpStatus.FORBIDDEN, "access.request-denied"),
        INVALID_CREDENTIALS("INVALID_CREDENTIALS", HttpStatus.UNAUTHORIZED, "access.invalid-credentials"),
        READ_CONTEXT_CHANGED("READ_CONTEXT_CHANGED", HttpStatus.CONFLICT, "knowledge.context-changed"),
        BATCH_REQUEST_CONFLICT("BATCH_REQUEST_CONFLICT", HttpStatus.CONFLICT, "production.batch-conflict"),
        DRAFT_REVISION_CONFLICT("DRAFT_REVISION_CONFLICT", HttpStatus.CONFLICT, "production.draft-conflict"),
        PROJECT_REVISION_CONFLICT("PROJECT_REVISION_CONFLICT", HttpStatus.CONFLICT, "planning.revision-conflict"),
        REVIEW_STATE_CONFLICT("REVIEW_STATE_CONFLICT", HttpStatus.CONFLICT, "moderation.state-conflict"),
        IMPORT_PREVIEW_CONFLICT("IMPORT_PREVIEW_CONFLICT", HttpStatus.CONFLICT, "production.import-conflict"),
        READ_RETRY("READ_RETRY", HttpStatus.SERVICE_UNAVAILABLE, "knowledge.read-retry"),
        EXPORT_SOURCE_RESTRICTED("EXPORT_SOURCE_RESTRICTED", HttpStatus.FORBIDDEN, "research.source-restricted"),
        EXPORT_INCOMPLETE("EXPORT_INCOMPLETE", HttpStatus.CONFLICT, "research.export-incomplete"),
        UPLOAD_TOO_LARGE("UPLOAD_TOO_LARGE", HttpStatus.PAYLOAD_TOO_LARGE, "production.upload-limit");

        private final String wireCode;
        private final HttpStatus status;
        private final String messageKey;

        Code(String wireCode, HttpStatus status, String messageKey) {
            this.wireCode = wireCode;
            this.status = status;
            this.messageKey = messageKey;
        }

        @Override public String code() { return wireCode; }
        @Override public String message() { return MESSAGES.getString(messageKey); }
        @Override public FailureCategory category() {
            return switch (status) {
                case BAD_REQUEST, PAYLOAD_TOO_LARGE -> FailureCategory.VALIDATION;
                case UNAUTHORIZED -> FailureCategory.AUTHENTICATION;
                case FORBIDDEN -> FailureCategory.AUTHORIZATION;
                case NOT_FOUND -> FailureCategory.NOT_FOUND;
                case CONFLICT -> FailureCategory.CONFLICT;
                default -> FailureCategory.DEPENDENCY;
            };
        }
    }

    /** 只携带调用端可见的状态、稳定代码及可公开提示。 */
    public static final class Problem extends BusinessException {
        private final HttpStatus status;
        private final String code;

        private Problem(HttpStatus status, String code, ErrorCode error, String message, Throwable cause) {
            super(error, message, cause);
            this.status = status;
            this.code = code;
        }

        public HttpStatus status() { return status; }
        public String code() { return code; }
    }

    /** 从项目消息资源构造按契约返回的业务错误。 */
    public static Problem problem(Code code) {
        return new Problem(code.status, code.code(), code, code.message(), null);
    }

    public static Problem missing() { return problem(Code.NOT_FOUND); }
    /** 细分校验错误供服务端定位，V1 继续返回原 INVALID_ARGUMENT 协议值。 */
    public static Problem invalid(ErrorCode error) { return invalid(error, null); }

    public static Problem invalid(ErrorCode error, Throwable cause) {
        return new Problem(HttpStatus.BAD_REQUEST, Code.INVALID_ARGUMENT.code(), error, error.message(), cause);
    }

    /** 保留调用端依赖的模型错误码及工作区提示，底层原因只留在进程内。 */
    public static Problem dependency(ErrorCode error, String message, Throwable cause) {
        return new Problem(HttpStatus.BAD_GATEWAY, error.code(), error, message, cause);
    }
    public static Problem forbidden() { return problem(Code.FORBIDDEN); }
    public static Problem changed() { return problem(Code.READ_CONTEXT_CHANGED); }
    public static Problem batchConflict() { return problem(Code.BATCH_REQUEST_CONFLICT); }
    public static Problem draftConflict() { return problem(Code.DRAFT_REVISION_CONFLICT); }
    public static Problem projectConflict() { return problem(Code.PROJECT_REVISION_CONFLICT); }
    public static Problem reviewConflict() { return problem(Code.REVIEW_STATE_CONFLICT); }
    public static Problem unavailable() { return problem(Code.READ_RETRY); }

    /** 来源受限和依赖不完整需给客户端不同的办理结果。 */
    public static Problem exportBlocked(boolean sourceRestricted) {
        return problem(sourceRestricted ? Code.EXPORT_SOURCE_RESTRICTED : Code.EXPORT_INCOMPLETE);
    }

    /** 让安全过滤器与控制器共享追踪标识和 Problem 字段。 */
    public static Map<String, Object> payload(HttpServletRequest request, Problem problem) {
        String trace = (String) request.getAttribute("traceId");
        var error = new LinkedHashMap<String, Object>();
        error.put("type", "urn:bizatlas:problem:" + problem.code().toLowerCase(Locale.ROOT));
        error.put("title", problem.getMessage());
        error.put("status", problem.status().value());
        error.put("code", problem.code());
        error.put("message", problem.getMessage());
        error.put("traceId", trace == null ? UUID.randomUUID().toString() : trace);
        return error;
    }

    /** 业务错误和解析错误使用同一安全响应。 */
    @ExceptionHandler(Problem.class)
    ResponseEntity<Map<String, Object>> domain(Problem error, HttpServletRequest request) {
        return ResponseEntity.status(error.status()).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(payload(request, error));
    }

    @ExceptionHandler({ServletRequestBindingException.class, MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class})
    ResponseEntity<Map<String, Object>> badRequest(HttpServletRequest request) {
        return domain(problem(Code.INVALID_ARGUMENT), request);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String, Object>> uploadLimit(HttpServletRequest request) {
        return domain(problem(Code.UPLOAD_TOO_LARGE), request);
    }
}
