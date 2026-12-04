package bizatlas.v2.authority.interfaces;

import java.util.List;
import java.util.Map;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.application.McpSearchCandidates;
import bizatlas.v2.authority.application.ReadSearchFacets;
import bizatlas.v2.authority.application.ReadMcpCatalog;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.SearchFacetErrorCode;
import bizatlas.v2.contracts.SearchFacets;
import com.fasterxml.jackson.annotation.JsonInclude;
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

/** 浏览器分面的内部授权入口。查询短语仅用于匹配冻结系统名，全文候选仍由 Search 提供。 */
@RestController
class SearchFacetAuthorityApi {
    static final String PATH = AuthorityApi.ROOT + "/{sequence}/search-facets";
    private final ReadSearchFacets facets;

    SearchFacetAuthorityApi(ReadSearchFacets facets) { this.facets = facets; }

    @PostMapping(PATH)
    ResponseEntity<Receipt> select(@AuthenticationPrincipal Jwt user, @PathVariable String sequence, @RequestBody Input input) {
        long release = ExactKnowledge.parseNumber(sequence);
        if (input.references() == null || input.references().size() > McpSearchCandidates.MAX_REFERENCES
                || input.browse() && !input.references().isEmpty()
                || input.phrase() != null && (input.browse() || input.offset() == null || input.phrase().isBlank()
                    || input.phrase().codePointCount(0, input.phrase().length()) > 200 || !SearchFacets.structuredQuery(input.phrase()))
                || input.offset() != null && (input.offset() < 0 || input.offset() >= McpSearchCandidates.MAX_REFERENCES)
                || input.topic() != null && !input.topic().matches("[a-z][a-z0-9-]{0,79}")) {
            throw new ValidationException(SearchFacetErrorCode.INVALID);
        }
        var filters = SearchFacets.normalize(input.filters() == null ? Map.of() : input.filters());
        var selected = input.references().stream().map(ref -> ExactKnowledge.parseReference(release, ref)).distinct().toList();
        var result = facets.select(AuthorityApi.identity(user), release, input.topic(), input.browse(), selected, filters,
                input.offset(), input.phrase());
        AuthorityApi.requireVisible(result.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Receipt(release, result.policyEpoch(),
                result.value().items(), result.value().facets(), result.value().order(), result.value().promoted()));
    }

    @ExceptionHandler(ValidationException.class)
    ResponseEntity<Void> invalid() { return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build(); }

    @ExceptionHandler({BusinessException.class, DataAccessException.class, TransactionException.class})
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
    }

    record Input(String topic, List<String> references, boolean browse, Map<String, List<String>> filters, Integer offset, String phrase) {}
    record Receipt(long sequence, long policyEpoch, List<McpSearchCandidates.Item> items, List<SearchFacets.Facet> facets,
                   @JsonInclude(JsonInclude.Include.NON_NULL) List<ReadMcpCatalog.Ref> order,
                   @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ReadMcpCatalog.Ref> promoted) {}
}
