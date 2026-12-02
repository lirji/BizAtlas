package bizatlas.v2.authority.interfaces;

import java.util.List;

import bizatlas.v2.authority.GovernanceSandbox;
import bizatlas.v2.authority.application.SubmitReview;
import bizatlas.v2.authority.domain.ReviewSubmission;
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

/** 以精确作者快照跨服务送审，继续使用现有治理审核。 */
@RestController
@ConditionalOnProperty(prefix = "bizatlas.authority", name = {"governance.enabled", "review-intake.enabled"}, havingValue = "true")
class ReviewIntakeApi {
    static final String PATH = "/api/v2/knowledge/reference/governance/drafts/{draftId}/reviews";
    static final String SUBMIT_SCOPE = "SCOPE_knowledge.review.submit";
    static final String DRAFT_SCOPE = "SCOPE_production.draft.read";
    private final SubmitReview submissions;

    ReviewIntakeApi(SubmitReview submissions, @Value("${spring.datasource.url}") String database) {
        GovernanceSandbox.requireDatabase(database);
        this.submissions = submissions;
    }

    /** 仅接受已预览的草稿修订和插图标识，不从请求正文接收草稿正文。 */
    @PostMapping(PATH)
    SubmitReview.Receipt submit(@AuthenticationPrincipal Jwt user, @PathVariable String draftId,
                                @RequestHeader("Idempotency-Key") String key, @RequestBody Input input) {
        ReviewSubmission command;
        try {
            command = new ReviewSubmission(draftId, GovernanceApi.commandKey(key), input.revision(), input.images());
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "送审需要精确草稿、修订和预览插图集合");
        }
        return submissions.execute(AuthorityApi.identity(user), command, user.getTokenValue());
    }

    @ExceptionHandler(SubmitReview.Rejected.class)
    ResponseEntity<Void> rejected(SubmitReview.Rejected rejection) {
        var status = switch (rejection.problem()) {
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case MISSING -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            case INCOMPLETE -> HttpStatus.UNPROCESSABLE_CONTENT;
            case UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        return ResponseEntity.status(status).build();
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class})
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }

    record Input(long revision, List<String> images) {}
}
