package bizatlas.v2.authority.interfaces;

import java.util.UUID;

import bizatlas.v2.authority.application.DecideReview;
import bizatlas.v2.authority.application.PublishReview;
import bizatlas.v2.authority.application.WithdrawReview;
import bizatlas.v2.authority.domain.ReviewDecision;
import bizatlas.v2.authority.domain.ReviewRelease;
import bizatlas.v2.authority.domain.ReviewWithdrawal;
import bizatlas.v2.authority.GovernanceSandbox;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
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
    private final WithdrawReview withdrawals;
    private final DecideReview decisions;
    private final PublishReview releases;

    GovernanceApi(WithdrawReview withdrawals, DecideReview decisions, PublishReview releases,
                  @Value("${spring.datasource.url}") String database) {
        GovernanceSandbox.requireDatabase(database);
        this.withdrawals = withdrawals;
        this.decisions = decisions;
        this.releases = releases;
    }

    /** 用规范命令键和当前身份提交撤回，返回精确失效事件回执。 */
    @PostMapping(WITHDRAW_PATH)
    WithdrawReview.Receipt withdraw(@AuthenticationPrincipal Jwt user, @PathVariable long reviewId,
                                    @RequestHeader("Idempotency-Key") String key, @RequestBody Input input) {
        var subject = AuthorityApi.identity(user);
        ReviewWithdrawal command;
        try {
            command = new ReviewWithdrawal(reviewId, commandKey(key), input.reason());
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "撤回需要审核单、命令键及有效理由");
        }
        return withdrawals.execute(subject, command);
    }

    record Input(String reason) {}

    /** 提交批准或退回，快照及插图引用保持为送审时的精确版本。 */
    @PostMapping(DECISION_PATH)
    DecideReview.Receipt decide(@AuthenticationPrincipal Jwt user, @PathVariable long reviewId,
                                @RequestHeader("Idempotency-Key") String key, @RequestBody DecisionInput input) {
        var subject = AuthorityApi.identity(user);
        ReviewDecision command;
        try {
            command = new ReviewDecision(reviewId, commandKey(key), input.action(), input.reason());
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "审核需要审核单、命令键、决定及有效理由");
        }
        return decisions.execute(subject, command);
    }

    record DecisionInput(ReviewDecision.Action action, String reason) {}

    /** 将已批准快照纳入新探索清单，返回同一事务的精确出箱回执。 */
    @PostMapping(RELEASE_PATH)
    PublishReview.Receipt release(@AuthenticationPrincipal Jwt user, @PathVariable long reviewId,
                                  @RequestHeader("Idempotency-Key") String key, @RequestBody Input input) {
        var subject = AuthorityApi.identity(user);
        ReviewRelease command;
        try {
            command = new ReviewRelease(reviewId, commandKey(key), input.reason());
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "发布需要审核单、命令键及有效理由");
        }
        return releases.execute(subject, command);
    }

    private static UUID commandKey(String key) {
        UUID canonical = UUID.fromString(key);
        if (!canonical.toString().equalsIgnoreCase(key)) {
            throw new IllegalArgumentException();
        }
        return canonical;
    }

    @ExceptionHandler(WithdrawReview.Rejected.class)
    ResponseEntity<Void> rejected(WithdrawReview.Rejected rejection) {
        HttpStatus status = switch (rejection.problem()) {
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case MISSING -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
        };
        return ResponseEntity.status(status).build();
    }

    @ExceptionHandler(DecideReview.Rejected.class)
    ResponseEntity<Void> rejectedDecision(DecideReview.Rejected rejection) {
        HttpStatus status = switch (rejection.problem()) {
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case MISSING -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            case REVIEW_ASSETS -> HttpStatus.UNPROCESSABLE_CONTENT;
        };
        return ResponseEntity.status(status).build();
    }

    @ExceptionHandler(PublishReview.Rejected.class)
    ResponseEntity<Void> rejectedRelease(PublishReview.Rejected rejection) {
        HttpStatus status = switch (rejection.problem()) {
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case MISSING -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            case INVALID_CONTENT -> HttpStatus.UNPROCESSABLE_CONTENT;
        };
        return ResponseEntity.status(status).build();
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class})
    ResponseEntity<Void> authorityUnavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }
}
