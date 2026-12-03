package bizatlas.v2.authority.interfaces;

import java.util.List;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.application.McpSearchCandidates;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.McpCatalogErrorCode;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** V2 Search 的分页候选只以调用者自身的授权读取，Authority 不接收用户搜索词。 */
@RestController
class McpSearchAuthorityApi {
    static final String PATH = AuthorityApi.ROOT + "/{sequence}/mcp/search-candidates";
    private final McpSearchCandidates candidates;

    McpSearchAuthorityApi(McpSearchCandidates candidates) {
        this.candidates = candidates;
    }

    @PostMapping(PATH)
    ResponseEntity<Receipt> verify(@AuthenticationPrincipal Jwt user, @PathVariable String sequence, @RequestBody Input input) {
        long release = ExactKnowledge.parseNumber(sequence);
        if (input.references() == null || input.references().size() > McpSearchCandidates.MAX_REFERENCES
                || input.topic() != null && !input.topic().matches("[a-z][a-z0-9-]{0,79}")) {
            throw new ValidationException(McpCatalogErrorCode.INVALID_SEARCH_CANDIDATES);
        }
        var selected = input.references().stream().map(ref -> ExactKnowledge.parseReference(release, ref)).distinct().toList();
        var result = candidates.verify(AuthorityApi.identity(user), release, input.topic(), selected);
        AuthorityApi.requireVisible(result.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Receipt(release, result.policyEpoch(), result.value()));
    }

    @ExceptionHandler(ValidationException.class)
    ResponseEntity<Void> invalid() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
    }

    record Input(String topic, List<String> references) {}
    record Receipt(long sequence, long policyEpoch, List<McpSearchCandidates.Item> items) {}
}
