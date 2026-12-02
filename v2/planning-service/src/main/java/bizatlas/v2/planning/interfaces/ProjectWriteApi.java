package bizatlas.v2.planning.interfaces;

import bizatlas.projectcontext.ProjectContext;
import bizatlas.projectcontext.ProjectContextRules;
import bizatlas.v2.planning.application.ProjectWrites;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** 创建、修订只在独立写入演练中接收客户端幂等键。 */
@RestController
@ConditionalOnProperty(name = "bizatlas.planning.write-enabled", havingValue = "true")
class ProjectWriteApi {
    static final String CHOICES = ProjectReadApi.ROOT + "/{key}/choices";
    private final ProjectWrites writes;
    private final ObjectMapper json;

    ProjectWriteApi(ProjectWrites writes, ObjectMapper json) {
        this.writes = writes;
        this.json = json;
    }

    /** 返回创建时保存的原始修订。 */
    @PostMapping(ProjectReadApi.ROOT)
    @ResponseStatus(HttpStatus.CREATED)
    ProjectReadApi.RevisionReceipt create(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
            @RequestHeader("Idempotency-Key") String request, @RequestBody ProjectWrites.Create input) {
        ProjectReadApi.validateWorkspace(workspace);
        var receipt = writes.create(caller.getClaimAsString("iss"), caller.getSubject(), workspace,
                ProjectReadApi.projectKey(request), input);
        return ProjectReadApi.project(receipt, json);
    }

    /** 选择与修订在一次提交中更新，重放时可查原请求。 */
    @PostMapping(CHOICES)
    ProjectReadApi.RevisionReceipt revise(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
            @PathVariable String key, @RequestHeader("If-Match") int expected, @RequestHeader("Idempotency-Key") String request,
            @RequestBody ProjectContext input) {
        ProjectReadApi.validateWorkspace(workspace);
        var receipt = writes.revise(caller.getClaimAsString("iss"), caller.getSubject(), workspace, ProjectReadApi.projectKey(key),
                expected, ProjectReadApi.projectKey(request), input);
        return ProjectReadApi.project(receipt, json);
    }

    @ExceptionHandler(ProjectWrites.Rejected.class)
    ProblemDetail rejected(ProjectWrites.Rejected failure) {
        return switch (failure.reason()) {
            case INVALID -> problem(HttpStatus.BAD_REQUEST, "PROJECT_INVALID");
            case FORBIDDEN -> problem(HttpStatus.FORBIDDEN, "PROJECT_FORBIDDEN");
            case MISSING -> problem(HttpStatus.NOT_FOUND, "PROJECT_NOT_FOUND");
            case CONFLICT -> problem(HttpStatus.CONFLICT, "PROJECT_REVISION_CONFLICT");
            case SYSTEM_UNAVAILABLE -> problem(HttpStatus.BAD_REQUEST, "PROJECT_SYSTEM_UNAVAILABLE");
            case UNAVAILABLE -> problem(HttpStatus.SERVICE_UNAVAILABLE, "PROJECT_UNAVAILABLE");
        };
    }

    @ExceptionHandler(ProjectContextRules.Invalid.class)
    ProblemDetail invalid(ProjectContextRules.Invalid failure) {
        var result = problem(HttpStatus.BAD_REQUEST, "PROJECT_CONTEXT_INVALID");
        result.setProperty("reason", failure.reason().name());
        return result;
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class, JacksonException.class})
    ProblemDetail unavailable() {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "PROJECT_UNAVAILABLE");
    }

    private static ProblemDetail problem(HttpStatus status, String code) {
        var detail = ProblemDetail.forStatus(status);
        detail.setProperty("code", code);
        return detail;
    }
}
