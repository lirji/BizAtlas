package bizatlas.v2.authority.interfaces;

import java.util.UUID;

import bizatlas.v2.authority.application.WithdrawReview;
import bizatlas.v2.authority.domain.ReviewWithdrawal;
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

/** 隔离副本中迁移首条治理命令，真实空间管理权由权威层二次核对。 */
@RestController
@ConditionalOnProperty(prefix = "bizatlas.authority.governance", name = "enabled", havingValue = "true")
class GovernanceApi {
    static final String WITHDRAW_PATH = "/api/v2/knowledge/reference/governance/reviews/{reviewId}/withdraw";
    static final String WITHDRAW_SCOPE = "SCOPE_knowledge.review.withdraw";
    private final WithdrawReview useCase;

    GovernanceApi(WithdrawReview useCase, @Value("${spring.datasource.url}") String database) {
        if (!database.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{1,5}/bizatlas_v2_governance_sandbox_[a-z0-9_]+(\\?connectionTimeZone=UTC)?")) {
            throw new IllegalArgumentException("治理写入口当前只用于 V2 专用迁移演练库");
        }
        this.useCase = useCase;
    }

    /** 用规范命令键和当前身份提交撤回，返回精确失效事件回执。 */
    @PostMapping(WITHDRAW_PATH)
    WithdrawReview.Receipt withdraw(@AuthenticationPrincipal Jwt user, @PathVariable long reviewId,
                                    @RequestHeader("Idempotency-Key") String key, @RequestBody Input input) {
        var subject = AuthorityApi.identity(user);
        ReviewWithdrawal command;
        try {
            UUID requestKey = UUID.fromString(key);
            if (!requestKey.toString().equalsIgnoreCase(key)) {
                throw new IllegalArgumentException();
            }
            command = new ReviewWithdrawal(reviewId, requestKey, input.reason());
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "撤回需要审核单、命令键及有效理由");
        }
        return useCase.execute(subject, command);
    }

    record Input(String reason) {}

    @ExceptionHandler(WithdrawReview.Rejected.class)
    ResponseEntity<Void> rejected(WithdrawReview.Rejected rejection) {
        HttpStatus status = switch (rejection.problem()) {
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case MISSING -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
        };
        return ResponseEntity.status(status).build();
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class})
    ResponseEntity<Void> authorityUnavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }
}
