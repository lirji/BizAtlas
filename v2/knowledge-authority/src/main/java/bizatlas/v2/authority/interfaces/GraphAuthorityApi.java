package bizatlas.v2.authority.interfaces;

import java.util.List;

import bizatlas.v2.authority.application.MembershipRepository;
import bizatlas.v2.authority.application.VerifyMembership;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.ExactPath;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 图谱候选只包含稳定引用，业务依据在权威用当次调用者身份读取。 */
@RestController
class GraphAuthorityApi {
    static final String TOPOLOGY = AuthorityApi.ROOT + "/{sequence}/graph-edges";
    static final String DETAIL = AuthorityApi.ROOT + "/{sequence}/paths/describe";
    static final String REBUILD_SCOPE = "SCOPE_knowledge.graph.rebuild";
    private static final int PAGE_SIZE = 100;
    private final VerifyMembership knowledge;

    GraphAuthorityApi(VerifyMembership knowledge) {
        this.knowledge = knowledge;
    }

    /** 重建拓扑时要求每页同一策略修订；端点不在清单时不输出该关系。 */
    @GetMapping(TOPOLOGY)
    ResponseEntity<Topology> topology(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
            @RequestParam(required = false) String after, @RequestParam(required = false) Long policyEpoch) {
        long release;
        ExactKnowledge cursor;
        try {
            release = ExactKnowledge.parseNumber(sequence);
            cursor = after == null ? null : ExactKnowledge.parseReference(release, after);
            if ((cursor != null && policyEpoch == null) || (policyEpoch != null && policyEpoch < 1)) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var result = knowledge.graphRows(AuthorityApi.identity(user), release, cursor, PAGE_SIZE);
        AuthorityApi.requireVisible(result.decision());
        if (policyEpoch != null && policyEpoch != result.policyEpoch()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Topology(release, result.policyEpoch(), result.value()));
    }

    /** 一次性核对每个端点和关系，再将业务正文交给图谱读取方。 */
    @PostMapping(DETAIL)
    ResponseEntity<Description> describe(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
            @RequestBody AuthorityApi.PathInput input) {
        ExactPath path;
        try {
            path = ExactPath.parse(sequence, input.nodes(), input.relations());
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var result = knowledge.describePath(AuthorityApi.identity(user), path);
        AuthorityApi.requireVisible(result.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Description(path.nodes().getFirst().sequence(), result.value()));
    }

    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class})
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }

    record Topology(long sequence, long policyEpoch, List<MembershipRepository.GraphEdge> edges) {}
    record Description(long sequence, List<MembershipRepository.GraphDetail> edges) {}
}
