package bizatlas.v2.production.interfaces;

import bizatlas.draft.DraftContentRules;
import bizatlas.v2.production.application.DraftSaves;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** 影子工作稿写入复用读取投影，未开启时不注册写路由。 */
@RestController
@ConditionalOnProperty(name = "bizatlas.production.draft-write-enabled", havingValue = "true")
class DraftSaveApi {
    private final DraftSaves saves;
    private final ObjectMapper json;

    DraftSaveApi(DraftSaves saves, ObjectMapper json) {
        this.saves = saves;
        this.json = json;
    }

    /** 以当前作者权限保存带修订号的草稿。 */
    @PutMapping(DraftReadApi.DETAIL)
    DraftReadApi.Draft save(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                           @PathVariable String id, @RequestBody DraftSaves.Command command) {
        DraftReadApi.validateWorkspace(workspace);
        var result = saves.save(caller.getClaimAsString("iss"), caller.getSubject(), workspace, DraftReadApi.resourceId(id), command);
        return DraftReadApi.project(result, json);
    }

    @ExceptionHandler(DraftSaves.Rejected.class)
    ProblemDetail rejected(DraftSaves.Rejected failure) {
        return switch (failure.reason()) {
            case INVALID -> problem(HttpStatus.BAD_REQUEST, "DRAFT_INVALID");
            case CLASSIFICATION -> problem(HttpStatus.BAD_REQUEST, "DRAFT_CLASSIFICATION_INVALID");
            case FORBIDDEN -> problem(HttpStatus.FORBIDDEN, "DRAFT_FORBIDDEN");
            case MISSING -> problem(HttpStatus.NOT_FOUND, "DRAFT_NOT_FOUND");
            case CONFLICT -> problem(HttpStatus.CONFLICT, "DRAFT_REVISION_CONFLICT");
            case UNAVAILABLE -> problem(HttpStatus.SERVICE_UNAVAILABLE, "DRAFT_UNAVAILABLE");
        };
    }

    @ExceptionHandler(DraftContentRules.Invalid.class)
    ProblemDetail invalid(DraftContentRules.Invalid failure) {
        var response = problem(HttpStatus.BAD_REQUEST, "DRAFT_CONTENT_INVALID");
        response.setProperty("validationKey", failure.key());
        return response;
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class, JacksonException.class})
    ProblemDetail unavailable() {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "DRAFT_UNAVAILABLE");
    }

    private static ProblemDetail problem(HttpStatus status, String code) {
        var detail = ProblemDetail.forStatus(status);
        detail.setProperty("code", code);
        return detail;
    }
}
