package bizatlas.v2.authority.interfaces;

import java.util.List;

import bizatlas.v2.authority.application.MembershipRepository.HistoryOwner;
import bizatlas.v2.authority.application.VerifyMembership;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 仅供会话服务识别已绑定的原所有人，并回查历史来源披露。 */
@RestController
class HistoryAuthorityApi {
    static final String OWNER = "/api/v2/knowledge/reference/assistant-owner";
    static final String VERIFY = AuthorityApi.ROOT + "/{sequence}/assistant-history/verify";
    static final String SCOPE = "SCOPE_knowledge.assistant.history";
    private static final int MAX_REFERENCES = 25;
    private final VerifyMembership authority;

    HistoryAuthorityApi(VerifyMembership authority) {
        this.authority = authority;
    }

    /** 只采用 JWT 当前绑定后的账号与空间，禁止调用者指定私有会话的归属。 */
    @GetMapping(OWNER)
    ResponseEntity<OwnerReceipt> owner(@AuthenticationPrincipal Jwt user) {
        var result = authority.historyOwner(AuthorityApi.identity(user));
        AuthorityApi.requireVisible(result.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new OwnerReceipt(result.value(), result.policyEpoch()));
    }

    /** 某条精确引用或其来源失效时，用整批许可结果阻止历史回答披露。 */
    @PostMapping(VERIFY)
    ResponseEntity<HistoryReceipt> history(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
            @RequestBody AuthorityApi.MembershipBatchInput input) {
        long release;
        List<ExactKnowledge> references;
        try {
            release = ExactKnowledge.parseNumber(sequence);
            if (input.references() == null || input.references().isEmpty() || input.references().size() > MAX_REFERENCES) {
                throw new IllegalArgumentException();
            }
            references = input.references().stream().map(ref -> ExactKnowledge.parseReference(release, ref)).distinct().toList();
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var result = authority.verifyHistory(AuthorityApi.identity(user), references);
        AuthorityApi.requireVisible(result.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new HistoryReceipt(release, result.policyEpoch(), result.value()));
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class})
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }

    record OwnerReceipt(HistoryOwner owner, long policyEpoch) {}
    record HistoryReceipt(long sequence, long policyEpoch, boolean allowed) {}
}
