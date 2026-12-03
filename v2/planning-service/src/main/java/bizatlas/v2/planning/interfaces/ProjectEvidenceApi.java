package bizatlas.v2.planning.interfaces;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.BusinessHttpStatus;
import bizatlas.projectcontext.ProjectContextRules;
import bizatlas.v2.planning.application.ProjectEvidenceReads;
import bizatlas.v2.planning.application.ProjectWrites;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;

/** 页面和导出每次读取项目精确修订与当下授权的设计依据。 */
@RestController
class ProjectEvidenceApi {
    static final String PATH = ProjectReadApi.ROOT + "/{key}/revisions/{revision}/evidence";
    private final ProjectEvidenceReads evidence;

    ProjectEvidenceApi(ProjectEvidenceReads evidence) {
        this.evidence = evidence;
    }

    @GetMapping(PATH)
    ResponseEntity<ProjectEvidenceReads.Evidence> evidence(@AuthenticationPrincipal Jwt caller,
            @RequestParam(required = false) String workspace, @PathVariable String key, @PathVariable int revision) {
        ProjectReadApi.validateWorkspace(workspace);
        if (revision < 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var result = evidence.read(caller.getClaimAsString("iss"), caller.getSubject(), caller.getTokenValue(), workspace,
                ProjectReadApi.projectKey(key), revision);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ProblemDetail> rejected(BusinessException failure) {
        return problemOf(failure.error());
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, JacksonException.class,
            RestClientException.class, ProjectContextRules.Invalid.class})
    ResponseEntity<ProblemDetail> unavailable() {
        return problemOf(ProjectWrites.Reason.UNAVAILABLE);
    }

    private static ResponseEntity<ProblemDetail> problemOf(bizatlas.contract.error.ErrorCode error) {
        var status = BusinessHttpStatus.resolve(error);
        var body = ProblemDetail.forStatus(status);
        body.setProperty("code", error.code());
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }
}
