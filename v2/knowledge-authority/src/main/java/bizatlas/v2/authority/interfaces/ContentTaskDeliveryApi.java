package bizatlas.v2.authority.interfaces;

import java.util.regex.Pattern;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.application.VerifyContentTaskDelivery;
import bizatlas.v2.authority.application.VerifyContentTaskDelivery.Target;
import bizatlas.v2.authority.application.VerifyContentTaskDelivery.Draft;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.GovernanceWorkspace;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;

/** Production 持原作者凭证验证工作台交付，响应不包含正文、方案或其他引用。 */
@RestController
class ContentTaskDeliveryApi {
    static final String PATH = "/api/v2/knowledge/reference/governance/content-task-delivery/verify";
    private static final Pattern MODULE = Pattern.compile("module\\.[a-z][a-z0-9-]*(?:\\.[a-z][a-z0-9-]*)+");
    private static final int MAX_KEY = 191;
    private final VerifyContentTaskDelivery verification;

    ContentTaskDeliveryApi(VerifyContentTaskDelivery verification) {
        this.verification = verification;
    }

    /** 固定本次要验收的探索发行成员，并在同一事务核验该成员归属。 */
    @PostMapping(PATH)
    ResponseEntity<Void> verify(@AuthenticationPrincipal Jwt caller, @RequestBody Input input) {
        if (!text(input.module()) || !MODULE.matcher(input.module()).matches()
                || input.target() != null && (!text(input.target().type()) || !text(input.target().topic()) || !text(input.target().domain()))
                || input.draft() != null && (input.draft().revision() < 1 || !canonicalUuid(input.draft().id()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var exact = new ExactKnowledge(input.release(), input.id(), input.version());
        var result = verification.verify(AuthorityApi.identity(caller), GovernanceWorkspace.key(input.workspace()),
                exact, input.module(), input.target(), input.draft());
        AuthorityApi.requireVisible(result.decision());
        return response(result.value() == VerifyContentTaskDelivery.Outcome.VERIFIED ? HttpStatus.NO_CONTENT : HttpStatus.UNPROCESSABLE_ENTITY);
    }

    private static boolean text(String value) { return value != null && !value.isBlank() && value.length() <= MAX_KEY; }

    private static boolean canonicalUuid(String id) {
        try {
            return id != null && java.util.UUID.fromString(id).toString().equals(id);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    @ExceptionHandler(ValidationException.class)
    ResponseEntity<Void> invalid() { return response(HttpStatus.BAD_REQUEST); }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<Void> forbidden() { return response(HttpStatus.FORBIDDEN); }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, JacksonException.class})
    ResponseEntity<Void> unavailable() { return response(HttpStatus.SERVICE_UNAVAILABLE); }

    private static ResponseEntity<Void> response(HttpStatus status) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).build();
    }

    record Input(long release, String id, long version, String module, Target target, String workspace, Draft draft) {}
}
