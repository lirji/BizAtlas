package bizatlas.v2.authority.interfaces;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.BusinessHttpStatus;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.application.ReadPlanningRecommendationIndex;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;

/** 规划使用原调用者令牌领取无项目文本的授权索引。 */
@RestController
final class PlanningRecommendationAuthorityApi {
    static final String WORKSPACE_INDEX = WorkspaceAccountApi.PLANNING_WORKSPACE + "/releases/{sequence}/recommendation-index";
    static final String WORKSPACE_CURRENT_INDEX = WorkspaceAccountApi.PLANNING_WORKSPACE + "/recommendation-index";
    private static final String PLANNING_SCOPE = "SCOPE_planning.read";
    private final ReadPlanningRecommendationIndex recommendation;

    PlanningRecommendationAuthorityApi(ReadPlanningRecommendationIndex recommendation) { this.recommendation = recommendation; }

    /** 参考空间授权和规划读范围必须同时有效，发行及策略修订供规划最终复核。 */
    @GetMapping(AuthorityApi.ROOT + "/{sequence}/planning-recommendation-index")
    ResponseEntity<Receipt> index(@AuthenticationPrincipal Jwt user, Authentication authentication, @PathVariable String sequence) {
        if (authentication.getAuthorities().stream().noneMatch(authority -> PLANNING_SCOPE.equals(authority.getAuthority()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        long release = ExactKnowledge.parseNumber(sequence);
        var read = recommendation.read(AuthorityApi.identity(user), release);
        AuthorityApi.requireVisible(read.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Receipt(release, read.policyEpoch(), read.value()));
    }

    /** 只交付该空间当前授权的推荐依据，调用方简报保持在规划服务。 */
    @GetMapping(WORKSPACE_INDEX)
    ResponseEntity<Receipt> workspaceIndex(@AuthenticationPrincipal Jwt user, @PathVariable String workspace, @PathVariable String sequence) {
        long release = ExactKnowledge.parseNumber(sequence);
        var read = recommendation.readWorkspace(AuthorityApi.identity(user), workspace, release);
        AuthorityApi.requireVisible(read.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Receipt(release, read.policyEpoch(), read.value()));
    }

    /** 最新目录保留已解析的探索发行序号，供浏览器新建时固定选型上下文。 */
    @GetMapping(WORKSPACE_CURRENT_INDEX)
    ResponseEntity<Receipt> workspaceCurrentIndex(@AuthenticationPrincipal Jwt user, @PathVariable String workspace) {
        var read = recommendation.currentWorkspace(AuthorityApi.identity(user), workspace);
        AuthorityApi.requireVisible(read.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Receipt(read.value().release(), read.policyEpoch(), read.value().index()));
    }

    @ExceptionHandler(ValidationException.class)
    ResponseEntity<Void> invalid() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<Void> rejected(BusinessException failure) {
        return ResponseEntity.status(BusinessHttpStatus.resolve(failure.error())).cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, JacksonException.class})
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
    }

    record Receipt(long release, long policyEpoch, ReadPlanningRecommendationIndex.Index index) {}
}
