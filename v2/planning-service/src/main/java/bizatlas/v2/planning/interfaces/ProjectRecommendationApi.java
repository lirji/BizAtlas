package bizatlas.v2.planning.interfaces;

import bizatlas.contract.error.BusinessException;
import bizatlas.projectcontext.ProjectContext;
import bizatlas.projectcontext.ProjectContextRules;
import bizatlas.projectcontext.ProjectRecommendations.Advice;
import bizatlas.v2.planning.application.ProjectRecommendationReads;
import bizatlas.v2.planning.application.ProjectWrites;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;

/** 项目研究推荐使用请求正文保留简报隐私，沿用已有规划读权限。 */
@RestController
final class ProjectRecommendationApi {
    static final String PATH = ProjectReadApi.ROOT + "/recommendations";
    static final String CATALOG = ProjectReadApi.ROOT + "/catalog";
    private final ProjectRecommendationReads recommendations;

    ProjectRecommendationApi(ProjectRecommendationReads recommendations) { this.recommendations = recommendations; }

    /** 允许编辑器显式固定旧发行，创建时以当前空间目录中的发行头为准。 */
    @GetMapping(CATALOG)
    ResponseEntity<ProjectRecommendationReads.Catalog> catalog(@AuthenticationPrincipal Jwt caller,
            @RequestParam(required = false) String workspace, @RequestParam(required = false) Long release) {
        ProjectReadApi.validateWorkspace(workspace);
        var result = recommendations.catalog(caller.getClaimAsString("iss"), caller.getSubject(), caller.getTokenValue(), workspace, release);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    @PostMapping(PATH)
    ResponseEntity<Advice> recommend(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
                                      @RequestBody Input input) {
        ProjectReadApi.validateWorkspace(workspace);
        var result = recommendations.recommend(caller.getClaimAsString("iss"), caller.getSubject(), caller.getTokenValue(), workspace,
                input.release(), input.context());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ProblemDetail> rejected(BusinessException failure) { return ProjectEvidenceApi.problemOf(failure.error()); }

    @ExceptionHandler(ProjectContextRules.Invalid.class)
    ResponseEntity<ProblemDetail> invalidContext() { return ProjectEvidenceApi.problemOf(ProjectWrites.Reason.CONTENT_INVALID); }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, JacksonException.class, RestClientException.class})
    ResponseEntity<ProblemDetail> unavailable() { return ProjectEvidenceApi.problemOf(ProjectWrites.Reason.UNAVAILABLE); }

    record Input(long release, ProjectContext context) {}
}
