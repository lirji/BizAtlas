package bizatlas.v2.authority.interfaces;

import bizatlas.v2.authority.domain.PublicationErrorCode;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import bizatlas.v2.authority.application.DecideReview;
import bizatlas.v2.authority.application.FormalReview;
import bizatlas.v2.authority.application.FormalComposition;
import bizatlas.v2.authority.application.PublishReview;
import bizatlas.v2.authority.application.WithdrawReview;
import bizatlas.v2.authority.domain.ReviewDecision;
import bizatlas.v2.authority.domain.GovernanceWorkspace;
import bizatlas.v2.authority.domain.ReviewRelease;
import bizatlas.v2.authority.domain.ReviewWithdrawal;
import bizatlas.v2.authority.GovernanceSandbox;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 隔离副本中的治理命令，真实空间管理权由权威层二次核对。 */
@RestController
@ConditionalOnProperty(prefix = "bizatlas.authority.governance", name = "enabled", havingValue = "true")
class GovernanceApi {
    static final String WITHDRAW_PATH = "/api/v2/knowledge/reference/governance/reviews/{reviewId}/withdraw";
    static final String WITHDRAW_SCOPE = "SCOPE_knowledge.review.withdraw";
    static final String DECISION_PATH = "/api/v2/knowledge/reference/governance/reviews/{reviewId}/decision";
    static final String DECISION_SCOPE = "SCOPE_knowledge.review.decide";
    static final String RELEASE_PATH = "/api/v2/knowledge/reference/governance/reviews/{reviewId}/release";
    static final String RELEASE_SCOPE = "SCOPE_knowledge.review.release";
    static final String FORMAL_REVIEW_PATH = "/api/v2/knowledge/reference/governance/reviews/{reviewId}/formal-review";
    static final String FORMAL_RELEASE_PATH = "/api/v2/knowledge/reference/governance/reviews/{reviewId}/formal-release";
    static final String FORMAL_COMPOSITION_PATH = "/api/v2/knowledge/reference/governance/reviews/{reviewId}/formal-composition";
    private final WithdrawReview withdrawals;
    private final DecideReview decisions;
    private final PublishReview releases;
    private final FormalReview formal;

    GovernanceApi(WithdrawReview withdrawals, DecideReview decisions, PublishReview releases, FormalReview formal,
                  @Value("${spring.datasource.url}") String database) {
        GovernanceSandbox.requireDatabase(database);
        this.withdrawals = withdrawals;
        this.decisions = decisions;
        this.releases = releases;
        this.formal = formal;
    }

    /** 用规范命令键和当前身份提交撤回，返回精确失效事件回执。 */
    @PostMapping(WITHDRAW_PATH)
    WithdrawReview.Receipt withdraw(@AuthenticationPrincipal Jwt user, @PathVariable long reviewId,
                                    @RequestHeader("Idempotency-Key") String key, @RequestBody Input input,
                                    @RequestParam(required = false) String workspace) {
        var subject = AuthorityApi.identity(user);
        ReviewWithdrawal command;
        try {
            command = new ReviewWithdrawal(reviewId, commandKey(key), input.reason());
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, PublicationErrorCode.INVALID_WITHDRAWAL.message(), invalid);
        }
        return withdrawals.execute(subject, GovernanceWorkspace.key(workspace), command);
    }

    record Input(String reason) {}
    record FormalInput(String reason, String relation, String bundle, List<String> additionalRelations,
                       List<String> additionalBundles) {}

    /** 提交批准或退回，快照及插图引用保持为送审时的精确版本。 */
    @PostMapping(DECISION_PATH)
    DecideReview.Receipt decide(@AuthenticationPrincipal Jwt user, @PathVariable long reviewId,
                                @RequestHeader("Idempotency-Key") String key, @RequestBody DecisionInput input,
                                @RequestParam(required = false) String workspace) {
        var subject = AuthorityApi.identity(user);
        ReviewDecision command;
        try {
            command = new ReviewDecision(reviewId, commandKey(key), input.action(), input.reason());
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, PublicationErrorCode.INVALID_DECISION.message(), invalid);
        }
        return decisions.execute(subject, GovernanceWorkspace.key(workspace), command);
    }

    record DecisionInput(ReviewDecision.Action action, String reason) {}

    /** 将已批准快照纳入新探索清单，返回同一事务的精确出箱回执。 */
    @PostMapping(RELEASE_PATH)
    PublishReview.Receipt release(@AuthenticationPrincipal Jwt user, @PathVariable long reviewId,
                                  @RequestHeader("Idempotency-Key") String key, @RequestBody ReleaseInput input,
                                  @RequestParam(required = false) String workspace) {
        var subject = AuthorityApi.identity(user);
        ReviewRelease command;
        try {
            command = new ReviewRelease(reviewId, commandKey(key), input.reason(), input.module());
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, PublicationErrorCode.INVALID_RELEASE.message(), invalid);
        }
        return releases.execute(subject, GovernanceWorkspace.key(workspace), command);
    }

    record ReleaseInput(String reason, String module) {}

    /** 返回当前正式条件、公开证据和调用者实际可执行的动作。 */
    @GetMapping(FORMAL_REVIEW_PATH)
    ResponseEntity<FormalReview.Status> formalStatus(@AuthenticationPrincipal Jwt user, Authentication authentication,
            @PathVariable long reviewId, @RequestParam(name = "relation", required = false) List<String> relations,
            @RequestParam(name = "bundle", required = false) List<String> bundles) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                formal.status(AuthorityApi.identity(user), reviewId, hasScope(authentication, ReviewIntakeApi.SUBMIT_SCOPE),
                        hasScope(authentication, DECISION_SCOPE), hasScope(authentication, RELEASE_SCOPE),
                        formalSelection(relations == null ? List.of() : relations, bundles == null ? List.of() : bundles)));
    }

    /** 提交者冻结同一组精确候选，绑定后续不同人员的复核输入。 */
    @PostMapping(FORMAL_COMPOSITION_PATH)
    FormalReview.Receipt submitComposition(@AuthenticationPrincipal Jwt user, @PathVariable long reviewId,
            @RequestHeader("Idempotency-Key") String key, @RequestBody FormalInput input) {
        return formal.execute(AuthorityApi.identity(user), formalCommand(reviewId, key, input), FormalReview.Action.SUBMIT);
    }

    /** 独立人员核实同一份精确证据并落具名审核回执。 */
    @PostMapping(FORMAL_REVIEW_PATH)
    FormalReview.Receipt formalApprove(@AuthenticationPrincipal Jwt user, @PathVariable long reviewId,
                                       @RequestHeader("Idempotency-Key") String key, @RequestBody FormalInput input) {
        return formal.execute(AuthorityApi.identity(user), formalCommand(reviewId, key, input), FormalReview.Action.APPROVE);
    }

    /** 发布者复查审核与来源许可后提交正式清单。 */
    @PostMapping(FORMAL_RELEASE_PATH)
    FormalReview.Receipt formalRelease(@AuthenticationPrincipal Jwt user, @PathVariable long reviewId,
                                       @RequestHeader("Idempotency-Key") String key, @RequestBody FormalInput input) {
        return formal.execute(AuthorityApi.identity(user), formalCommand(reviewId, key, input), FormalReview.Action.RELEASE);
    }

    private static FormalReview.Command formalCommand(long reviewId, String key, FormalInput input) {
        try {
            return new FormalReview.Command(reviewId, commandKey(key), input.reason(),
                    formalSelection(references(input.relation(), input.additionalRelations()),
                            references(input.bundle(), input.additionalBundles())));
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, PublicationErrorCode.INVALID_RELEASE.message(), invalid);
        }
    }

    private static List<String> references(String first, List<String> additional) {
        if (first == null) {
            if (additional != null && !additional.isEmpty()) throw new IllegalArgumentException();
            return List.of();
        }
        var refs = new ArrayList<String>();
        refs.add(first);
        if (additional != null) refs.addAll(additional);
        return refs;
    }

    private static FormalComposition.Selection formalSelection(List<String> relations, List<String> bundles) {
        try {
            return FormalComposition.Selection.parse(relations, bundles);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, PublicationErrorCode.INVALID_RELEASE.message(), invalid);
        }
    }

    private static boolean hasScope(Authentication authentication, String scope) {
        return authentication.getAuthorities().stream().anyMatch(value -> scope.equals(value.getAuthority()));
    }

    static UUID commandKey(String key) {
        UUID canonical = UUID.fromString(key);
        if (!canonical.toString().equalsIgnoreCase(key)) {
            throw new IllegalArgumentException();
        }
        return canonical;
    }

    @ExceptionHandler(WithdrawReview.Rejected.class)
    ResponseEntity<Void> rejected(WithdrawReview.Rejected rejection) {
        return PublicationHttpErrors.rejected(rejection);
    }

    @ExceptionHandler(DecideReview.Rejected.class)
    ResponseEntity<Void> rejectedDecision(DecideReview.Rejected rejection) {
        return PublicationHttpErrors.rejected(rejection);
    }

    @ExceptionHandler(PublishReview.Rejected.class)
    ResponseEntity<Void> rejectedRelease(PublishReview.Rejected rejection) {
        return PublicationHttpErrors.rejected(rejection);
    }

    @ExceptionHandler(FormalReview.Rejected.class)
    ResponseEntity<Void> rejectedFormal(FormalReview.Rejected rejection) {
        return PublicationHttpErrors.rejected(rejection);
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class})
    ResponseEntity<Void> authorityUnavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }
}
