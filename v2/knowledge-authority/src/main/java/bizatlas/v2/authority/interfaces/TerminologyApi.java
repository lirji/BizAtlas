package bizatlas.v2.authority.interfaces;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.application.ReadTerminology;
import bizatlas.v2.authority.application.VerifyMembership;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 术语检索与词条详情沿用知识权威的当前空间与精确探索发行。 */
@RestController
class TerminologyApi {
    private static final String TERMS = AuthorityApi.ROOT + "/{sequence}/terms";
    private final ReadTerminology read;

    TerminologyApi(ReadTerminology read) {
        this.read = read;
    }

    @GetMapping(TERMS)
    ResponseEntity<ReadTerminology.Page> terms(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
                                              @RequestParam(defaultValue = "") String q,
                                              @RequestParam(defaultValue = "false") boolean mentions) {
        return confirmed(read.search(AuthorityApi.identity(user), ExactKnowledge.parseNumber(sequence), q, mentions));
    }

    @GetMapping(TERMS + "/{code:[a-z][a-z0-9.-]{0,190}}")
    ResponseEntity<ReadTerminology.Detail> detail(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
                                                  @PathVariable String code) {
        return confirmed(read.detail(AuthorityApi.identity(user), ExactKnowledge.parseNumber(sequence), code));
    }

    @ExceptionHandler(ValidationException.class)
    ResponseEntity<Void> invalid() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
    }

    private static <T> ResponseEntity<T> confirmed(VerifyMembership.Read<T> result) {
        AuthorityApi.requireVisible(result.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result.value());
    }
}
