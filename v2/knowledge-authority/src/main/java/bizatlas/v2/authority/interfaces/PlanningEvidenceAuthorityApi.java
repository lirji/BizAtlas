package bizatlas.v2.authority.interfaces;

import java.util.List;
import java.util.regex.Pattern;

import bizatlas.v2.authority.application.ReadPlanningEvidence;
import bizatlas.v2.authority.application.ReadPlanningEvidence.SystemSelection;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;

/** 规划服务以原调用者申请固定发行的索引，响应附权威策略修订供交付前复查。 */
@RestController
final class PlanningEvidenceAuthorityApi {
    private static final int MAX_SYSTEMS = 12;
    private static final String PLANNING_SCOPE = "SCOPE_planning.read";
    private static final Pattern SYSTEM = Pattern.compile("[a-z][a-z0-9-]{0,79}/[a-z][a-z0-9.-]{0,120}");
    private final ReadPlanningEvidence evidence;

    PlanningEvidenceAuthorityApi(ReadPlanningEvidence evidence) {
        this.evidence = evidence;
    }

    @GetMapping(AuthorityApi.ROOT + "/{sequence}/planning-evidence")
    ResponseEntity<Receipt> evidence(@AuthenticationPrincipal Jwt user, Authentication authentication,
            @PathVariable String sequence, @RequestParam(name = "system", required = false) List<String> systems) {
        if (authentication.getAuthorities().stream().noneMatch(authority -> PLANNING_SCOPE.equals(authority.getAuthority()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        long release = ExactKnowledge.parseNumber(sequence);
        var selection = systems == null ? List.<SystemSelection>of() : selections(systems);
        var result = evidence.read(AuthorityApi.identity(user), release, selection);
        AuthorityApi.requireVisible(result.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Receipt(release, result.policyEpoch(), result.value()));
    }

    private static List<SystemSelection> selections(List<String> systems) {
        if (systems.size() > MAX_SYSTEMS || systems.stream().anyMatch(system -> !SYSTEM.matcher(system).matches())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return systems.stream().map(system -> {
            int slash = system.indexOf('/');
            return new SystemSelection(system.substring(0, slash), system.substring(slash + 1));
        }).distinct().toList();
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, JacksonException.class})
    ResponseEntity<Void> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
    }

    record Receipt(long release, long policyEpoch, List<ReadPlanningEvidence.ModuleEvidence> modules) {}
}
