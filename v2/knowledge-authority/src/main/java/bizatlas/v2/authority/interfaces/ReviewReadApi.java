package bizatlas.v2.authority.interfaces;

import java.util.List;
import java.util.UUID;

import bizatlas.v2.authority.application.ReadReviews;
import bizatlas.v2.authority.application.ReviewReadStore;
import bizatlas.v2.authority.domain.GovernanceWorkspace;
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
import org.springframework.web.bind.annotation.RequestParam;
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
    static final String HISTORY = ReviewIntakeApi.PATH;
    static final String SCOPE = "SCOPE_knowledge.review.read";
    private final ReadReviews reviews;

    ReviewReadApi(ReadReviews reviews) {
        this.reviews = reviews;
    }

    /** 返回当前空间待处理的审核列表。 */
    @GetMapping(QUEUE)
    ResponseEntity<List<ReviewReadStore.Entry>> queue(@AuthenticationPrincipal Jwt user, @RequestParam(required = false) String workspace) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                reviews.queue(AuthorityApi.identity(user), GovernanceWorkspace.key(workspace)));
    }

    /** 已发行和撤回的审核仍可从作者草稿定位，不占用待处理队列。 */
    @GetMapping(HISTORY)
    ResponseEntity<List<ReviewReadStore.Entry>> history(@AuthenticationPrincipal Jwt user, @PathVariable String draftId,
                                                        @RequestParam(required = false) String workspace) {
        requireUuid(draftId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                reviews.history(AuthorityApi.identity(user), GovernanceWorkspace.key(workspace), draftId));
    }

    /** 返回冻结修订、许可记录和可执行的批准提示。 */
    @GetMapping(DETAIL)
    ResponseEntity<ReadReviews.Detail> detail(JwtAuthenticationToken authentication, @PathVariable long reviewId,
                                               @RequestParam(required = false) String workspace) {
        requireReviewId(reviewId);
        var subject = AuthorityApi.identity(authentication.getToken());
        var scopes = authentication.getAuthorities();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reviews.detail(subject, GovernanceWorkspace.key(workspace), reviewId,
                scopes.stream().anyMatch(authority -> GovernanceApi.DECISION_SCOPE.equals(authority.getAuthority())),
                scopes.stream().anyMatch(authority -> GovernanceApi.RELEASE_SCOPE.equals(authority.getAuthority())),
                scopes.stream().anyMatch(authority -> GovernanceApi.WITHDRAW_SCOPE.equals(authority.getAuthority()))));
    }

    /** 只在该审核的原素材集合中读取图片。 */
    @GetMapping(value = IMAGE, produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> preview(@AuthenticationPrincipal Jwt user, @PathVariable long reviewId, @PathVariable String asset,
                                    @RequestParam(required = false) String workspace) {
        requireReviewId(reviewId);
        requireUuid(asset);
        var file = reviews.preview(AuthorityApi.identity(user), GovernanceWorkspace.key(workspace), reviewId, asset);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG).body(file.bytes());
    }

    private static void requireUuid(String value) {
        try {
            if (!UUID.fromString(value).toString().equals(value)) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    private static void requireReviewId(long reviewId) {
        if (reviewId < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    @ExceptionHandler(ReadReviews.Rejected.class)
    ResponseEntity<Void> rejected(ReadReviews.Rejected failure) {
        return PublicationHttpErrors.rejected(failure);
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class, JacksonException.class})
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }
}
