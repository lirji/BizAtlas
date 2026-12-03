package bizatlas.v2.planning.interfaces;

import java.util.List;
import java.util.UUID;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.planning.application.ProjectReads;
import bizatlas.v2.planning.application.ProjectReadStore;
import bizatlas.v2.planning.application.ProjectWrites;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 只交付项目本人持有的摘要及用户提交的历史上下文。 */
@RestController
class ProjectReadApi {
    static final String ROOT = "/api/v2/planning/projects";
    private static final String REVISION = ROOT + "/{key}/revisions/{revision}";
    private final ProjectReads reads;
    private final ObjectMapper json;

    ProjectReadApi(ProjectReads reads, ObjectMapper json) {
        this.reads = reads;
        this.json = json;
    }

    /** 缺省沿用 V1 空间顺序，优先个人空间。 */
    @GetMapping(ROOT)
    ResponseEntity<List<ProjectSummary>> projects(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace) {
        validateWorkspace(workspace);
        var rows = require(reads.list(caller.getClaimAsString("iss"), caller.getSubject(), caller.getTokenValue(), workspace)).stream()
                .map(project -> new ProjectSummary(project.key(), project.title(), project.release(), project.latestRevision()))
                .toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(rows);
    }

    /** 精确读取修订，响应中的上下文只含所属项目保存的数据。 */
    @GetMapping(REVISION)
    ResponseEntity<RevisionReceipt> revision(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) String workspace,
            @PathVariable String key, @PathVariable int revision) {
        validateWorkspace(workspace);
        if (revision < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var found = require(reads.revision(caller.getClaimAsString("iss"), caller.getSubject(), caller.getTokenValue(), workspace,
                projectKey(key), revision));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(project(found, json));
    }

    static String projectKey(String key) {
        try {
            String canonical = UUID.fromString(key).toString();
            if (canonical.equals(key)) {
                return canonical;
            }
        } catch (IllegalArgumentException invalid) {
            // 旧接口的稳定 ID 仅接受标准小写 UUID。
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }

    static RevisionReceipt project(ProjectReadStore.Revision found, ObjectMapper json) {
        var context = json.readTree(found.contextJson());
        if (!context.isObject()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        return new RevisionReceipt(found.key(), found.title(), found.release(), found.revision(), found.latestRevision(), context);
    }

    static void validateWorkspace(String workspace) {
        if (workspace != null && (workspace.isBlank() || workspace.length() > 191)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    private static <T> T require(ProjectReads.Read<T> read) {
        return switch (read.decision()) {
            case FOUND -> read.value();
            case MISSING -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            case FORBIDDEN -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            case UNAVAILABLE -> throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        };
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ProblemDetail> rejected(BusinessException failure) {
        return ProjectEvidenceApi.problemOf(failure.error());
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, JacksonException.class, RestClientException.class})
    ResponseEntity<ProblemDetail> unavailable() {
        return ProjectEvidenceApi.problemOf(ProjectWrites.Reason.UNAVAILABLE);
    }

    record ProjectSummary(String key, String title, long release, int latestRevision) {}
    record RevisionReceipt(String key, String title, long release, int revision, int latestRevision, JsonNode context) {}

    @Configuration(proxyBeanMethods = false)
    static class Security {
        @Bean
        SecurityFilterChain planningSecurity(HttpSecurity http,
                @Value("${bizatlas.planning.write-enabled:false}") boolean writeEnabled) throws Exception {
            return http.csrf(csrf -> csrf.disable())
                    .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                    .authorizeHttpRequests(request -> {
                        if (writeEnabled) {
                            request.requestMatchers(HttpMethod.POST, ROOT, ProjectWriteApi.CHOICES).hasAuthority("SCOPE_planning.write");
                        }
                        request
                            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                            .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/readiness").permitAll()
                            .requestMatchers(HttpMethod.GET, "/internal/v2/openapi").hasAuthority("SCOPE_openapi.read")
                            .requestMatchers(HttpMethod.GET, ROOT, REVISION, ProjectEvidenceApi.PATH, ProjectRecommendationApi.CATALOG)
                                    .hasAuthority("SCOPE_planning.read")
                            .requestMatchers(HttpMethod.POST, ProjectRecommendationApi.PATH).hasAuthority("SCOPE_planning.read")
                            .anyRequest().denyAll();
                    })
                    .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))
                    .build();
        }
    }
}
