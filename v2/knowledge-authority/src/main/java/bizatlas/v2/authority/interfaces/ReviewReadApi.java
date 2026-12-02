package bizatlas.v2.authority.interfaces;

import java.util.List;
import java.util.UUID;

import bizatlas.v2.authority.application.ReadReviews;
import bizatlas.v2.authority.application.ReviewReadStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;

/** 管理员可查看当前送审队列、历史快照和受限图片。 */
@RestController
@ConditionalOnProperty(prefix = "bizatlas.authority.governance", name = "enabled", havingValue = "true")
class ReviewReadApi {
    static final String QUEUE = "/api/v2/knowledge/reference/governance/reviews";
    static final String DETAIL = QUEUE + "/{reviewId}";
    static final String IMAGE = DETAIL + "/images/{asset}";
    static final String SCOPE = "SCOPE_knowledge.review.read";
    private final ReadReviews reviews;

    ReviewReadApi(ReadReviews reviews) {
        this.reviews = reviews;
    }

    /** 返回当前空间待处理的审核列表。 */
    @GetMapping(QUEUE)
    ResponseEntity<List<ReviewReadStore.Entry>> queue(@AuthenticationPrincipal Jwt user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reviews.queue(AuthorityApi.identity(user)));
    }

    /** 返回冻结修订、许可记录和可执行的批准提示。 */
    @GetMapping(DETAIL)
    ResponseEntity<ReadReviews.Detail> detail(JwtAuthenticationToken authentication, @PathVariable long reviewId) {
        requireReviewId(reviewId);
        var subject = AuthorityApi.identity(authentication.getToken());
        boolean hasDecisionScope = authentication.getAuthorities().stream()
                .anyMatch(authority -> GovernanceApi.DECISION_SCOPE.equals(authority.getAuthority()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reviews.detail(subject, reviewId, hasDecisionScope));
    }

    /** 只在该审核的原素材集合中读取图片。 */
    @GetMapping(value = IMAGE, produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> preview(@AuthenticationPrincipal Jwt user, @PathVariable long reviewId, @PathVariable String asset) {
        requireReviewId(reviewId);
        try {
            if (!UUID.fromString(asset).toString().equals(asset)) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var file = reviews.preview(AuthorityApi.identity(user), reviewId, asset);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG).body(file.bytes());
    }

    private static void requireReviewId(long reviewId) {
        if (reviewId < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    @ExceptionHandler(ReadReviews.Rejected.class)
    ResponseEntity<Void> rejected(ReadReviews.Rejected failure) {
        var status = switch (failure.problem()) {
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case MISSING -> HttpStatus.NOT_FOUND;
            case UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        return ResponseEntity.status(status).build();
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class, JacksonException.class})
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }
}
