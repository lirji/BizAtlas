package bizatlas.v2.authority.interfaces;

import java.util.List;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.application.VerifyIssuedDraftBases;
import bizatlas.v2.authority.domain.ExactKnowledge;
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

/** 生产端持原始作者凭证复核一个或多个新发行基准。 */
@RestController
class IssuedDraftBaseApi {
    static final String PATH = "/api/v2/knowledge/reference/governance/draft-bases/verify";
    static final String DRAFT_READ = "SCOPE_production.draft.read";
    static final String DRAFT_WRITE = "SCOPE_production.draft.write";
    private static final int MAX_BASES = 100;
    private final VerifyIssuedDraftBases bases;

    IssuedDraftBaseApi(VerifyIssuedDraftBases bases) {
        this.bases = bases;
    }

    /** 未匹配的精确版本不进入回执，整批在同一次策略读取内生成。 */
    @PostMapping(PATH)
    ResponseEntity<Receipt> verify(@AuthenticationPrincipal Jwt caller, @RequestBody Input input) {
        if (input.references() == null || input.references().isEmpty() || input.references().size() > MAX_BASES
                || input.references().stream().anyMatch(item -> item == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        List<ExactKnowledge> exact;
        try {
            exact = input.references().stream().map(ref -> new ExactKnowledge(ref.release(), ref.id(), ref.version())).distinct().toList();
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, null, invalid);
        }
        var checked = bases.verify(AuthorityApi.identity(caller), exact);
        AuthorityApi.requireVisible(checked.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Receipt(checked.value()));
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<Void> forbidden() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
    }

    record Input(List<Reference> references) {}
    record Reference(String id, long version, long release) {}
    record Receipt(List<VerifyIssuedDraftBases.Allowed> allowed) {}
}
