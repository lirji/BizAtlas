package bizatlas.v2.authority.interfaces;

import java.util.List;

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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 助手取证与普通全文投影权限独立，控制每次可交付的精确版本和文本长度。 */
@RestController
class AnswerAuthorityApi {
    static final String PATH = AuthorityApi.ROOT + "/{sequence}/answer-evidence";
    static final String SCOPE = "SCOPE_knowledge.assistant.context";
    private static final int MAX_EVIDENCE = 4;
    private final VerifyMembership verifier;

    AnswerAuthorityApi(VerifyMembership verifier) {
        this.verifier = verifier;
    }

    /** 保留请求中的候选顺序，以便应用对同一证据做生成前后复核。 */
    @PostMapping(PATH)
    ResponseEntity<Receipt> evidence(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
            @RequestBody AuthorityApi.MembershipBatchInput input) {
        long release;
        List<ExactKnowledge> references;
        try {
            release = ExactKnowledge.parseNumber(sequence);
            if (input.references() == null || input.references().isEmpty() || input.references().size() > MAX_EVIDENCE) {
                throw new IllegalArgumentException();
            }
            references = input.references().stream().map(ref -> ExactKnowledge.parseReference(release, ref)).distinct().toList();
            if (references.size() != input.references().size()) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var result = verifier.answerEvidence(AuthorityApi.identity(user), references);
        AuthorityApi.requireVisible(result.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Receipt(release, result.policyEpoch(), result.value()));
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class})
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }

    record Receipt(long sequence, long policyEpoch, List<VerifyMembership.AnswerEvidence> evidence) {}
}
