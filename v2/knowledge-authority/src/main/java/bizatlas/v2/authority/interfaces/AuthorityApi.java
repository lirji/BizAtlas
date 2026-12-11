package bizatlas.v2.authority.interfaces;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.domain.KnowledgeErrorCode;

import java.util.List;
import java.util.Set;

import bizatlas.v2.authority.application.MembershipRepository;
import bizatlas.v2.authority.application.VerifyMembership;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.ExactPath;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.ReferenceIllustration;
import bizatlas.v2.contracts.ExplorationBatchProjection;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authorization.AllAuthoritiesAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.security.authorization.AuthorityAuthorizationManager.hasAuthority;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 提供当前可见发行的成员、关系及授权投影回执。 */
@RestController
class AuthorityApi {
    static final String ROOT = "/api/v2/knowledge/reference/releases";
    private static final String READ_SCOPE = "SCOPE_knowledge.membership.read";
    private static final String DOCUMENT = ROOT + "/{sequence}/search-documents/{id}/{version}";
    private static final String DOCUMENTS = ROOT + "/{sequence}/search-documents";
    private static final String HEAD = ROOT + "/head";
    private static final String WITHDRAWAL = ROOT + "/{sequence}/withdrawals/{id}/{version}";
    private static final String PROJECTION_SCOPE = "SCOPE_knowledge.projection.read";
    private static final String REBUILD_SCOPE = "SCOPE_knowledge.projection.rebuild";
    private static final String MEMBER_BATCH = ROOT + "/{sequence}/memberships/verify";
    private static final int MAX_MEMBER_BATCH = 25;
    private static final int SEARCH_PAGE_SIZE = 20;
    private final VerifyMembership useCase;
    private final ObjectMapper json;

    AuthorityApi(VerifyMembership useCase, ObjectMapper json) {
        this.useCase = useCase;
        this.json = json;
    }

    /** 获取已提交的探索发行，客户端随后按此精确编号取证。 */
    @GetMapping(HEAD)
    ResponseEntity<HeadReceipt> head(@AuthenticationPrincipal Jwt user) {
        var read = useCase.head(identity(user));
        requireVisible(read.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new HeadReceipt(ExactKnowledge.WORKSPACE, ExactKnowledge.CHANNEL, read.value(), read.policyEpoch()));
    }

    /** 分别验证身份映射、当前空间权和精确成员。 */
    @GetMapping(ROOT + "/{sequence}/membership/{id}/{version}")
    ExactKnowledge check(@AuthenticationPrincipal Jwt user, @PathVariable String sequence, @PathVariable String id,
                         @PathVariable String version) {
        IdentitySubject subject = identity(user);
        ExactKnowledge reference;
        try {
            reference = ExactKnowledge.parse(sequence, id, version);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    invalid instanceof ValidationException checked ? checked.getMessage() : null, invalid);
        }
        requireVisible(useCase.verify(subject, reference));
        return reference;
    }

    /** 只回执整条路径是否通过当前权威校验，失败时不披露哪一条引用有差异。 */
    @PostMapping(ROOT + "/{sequence}/paths/verify")
    PathReceipt verifyPath(@AuthenticationPrincipal Jwt user, @PathVariable String sequence, @RequestBody PathInput input) {
        IdentitySubject subject = identity(user);
        ExactPath path;
        try {
            path = ExactPath.parse(sequence, input.nodes(), input.relations());
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    invalid instanceof ValidationException checked ? checked.getMessage() : null, invalid);
        }
        requireVisible(useCase.verifyPath(subject, path));
        return new PathReceipt(path.nodes().getFirst().sequence(), path.relations().size());
    }

    /** 资源服务藉此确认已登记素材的精确知识版本及当前用途。 */
    @GetMapping(ROOT + "/{sequence}/illustrations/{id}/{version}/{asset}")
    ResponseEntity<IllustrationReceipt> illustration(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
                                     @PathVariable String id, @PathVariable String version, @PathVariable String asset) {
        var subject = identity(user);
        ReferenceIllustration probe;
        try {
            probe = new ReferenceIllustration(ExactKnowledge.parse(sequence, id, version), asset);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    invalid instanceof ValidationException checked ? checked.getMessage() : null, invalid);
        }
        var binding = useCase.verifyIllustration(subject, probe);
        requireVisible(binding.decision());
        var response = ResponseEntity.ok().cacheControl(CacheControl.noStore());
        if (binding.value().sha256() != null) {
            response.header(ExplorationBatchProjection.MEDIA_CONTENT_SHA256, binding.value().sha256());
        }
        return response.body(new IllustrationReceipt(probe.reference().sequence(), id, probe.reference().version(), asset,
                ReferenceIllustration.REUSE));
    }

    /** 把精确公式定义作为可读取的知识回执交给计算调用方。 */
    @GetMapping(ROOT + "/{sequence}/calculations/{id}/{version}")
    CalculationReceipt calculation(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
                                   @PathVariable String id, @PathVariable String version) {
        var subject = identity(user);
        ExactKnowledge reference;
        try {
            reference = ExactKnowledge.parse(sequence, id, version);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    invalid instanceof ValidationException checked ? checked.getMessage() : null, invalid);
        }
        var read = useCase.calculation(subject, reference);
        requireVisible(read.decision());
        var definition = json.readTree(read.value());
        if (!definition.isObject()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        return new CalculationReceipt(reference, definition);
    }

    /** 投影进程按精确版本读取已生成的受控文本，回执随当前授权修订有效。 */
    @GetMapping(DOCUMENT)
    ResponseEntity<SearchDocumentReceipt> searchDocument(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
                                                         @PathVariable String id, @PathVariable String version) {
        var subject = identity(user);
        ExactKnowledge reference;
        try {
            reference = ExactKnowledge.parse(sequence, id, version);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    invalid instanceof ValidationException checked ? checked.getMessage() : null, invalid);
        }
        var read = useCase.searchDocument(subject, reference);
        requireVisible(read.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new SearchDocumentReceipt(reference, read.policyEpoch(), read.value()));
    }

    /** 分页器必须固定首段策略修订，避免把不同授权快照拼成一份基线。 */
    @GetMapping(DOCUMENTS)
    ResponseEntity<SearchPage> searchPage(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
            @RequestParam(required = false) String after, @RequestParam(required = false) Long policyEpoch) {
        long release;
        try {
            release = ExactKnowledge.parseNumber(sequence);
            if (after != null) {
                new ExactKnowledge(release, after, 1);
            }
            if ((after != null && policyEpoch == null) || (policyEpoch != null && policyEpoch < 1)) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var read = useCase.searchRows(identity(user), release, after, SEARCH_PAGE_SIZE);
        requireVisible(read.decision());
        if (policyEpoch != null && policyEpoch != read.policyEpoch()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        if (read.value().stream().anyMatch(row -> row.inputSha256() == null || row.title() == null
                || row.indexedText() == null || row.truncated() == null)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new SearchPage(release, read.policyEpoch(), read.value()));
    }

    /** 每次检索按当前调用者、请求发行和统一策略修订过滤精确候选。 */
    @PostMapping(MEMBER_BATCH)
    ResponseEntity<MembershipBatchReceipt> verifyMembers(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
                                                          @RequestBody MembershipBatchInput input) {
        long release;
        List<ExactKnowledge> candidates;
        try {
            release = ExactKnowledge.parseNumber(sequence);
            if (input.references() == null || input.references().size() > MAX_MEMBER_BATCH) {
                throw new ValidationException(KnowledgeErrorCode.CANDIDATES_TOO_MANY,
                        KnowledgeErrorCode.CANDIDATES_TOO_MANY.format(MAX_MEMBER_BATCH));
            }
            candidates = input.references().stream().map(candidate -> ExactKnowledge.parseReference(release, candidate)).distinct().toList();
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    invalid instanceof ValidationException checked ? checked.getMessage() : null, invalid);
        }
        var checked = useCase.verifyMembers(identity(user), release, candidates);
        requireVisible(checked.decision());
        var accepted = Set.copyOf(checked.value());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new MembershipBatchReceipt(release, checked.policyEpoch(), candidates.stream().filter(accepted::contains).toList()));
    }

    static IdentitySubject identity(Jwt user) {
        try {
            return new IdentitySubject(user.getClaimAsString("iss"), user.getSubject());
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    static void requireVisible(VerifyMembership.Decision decision) {
        switch (decision) {
            case MEMBER -> { }
            case ABSENT -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            case FORBIDDEN -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            case UNAVAILABLE -> throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    record PathInput(List<String> nodes, List<String> relations) {}
    record PathReceipt(long sequence, int hops) {}
    record IllustrationReceipt(long sequence, String knowledgeId, long version, String assetId, String reuse) {}
    record CalculationReceipt(ExactKnowledge reference, JsonNode definition) {}
    record SearchDocumentReceipt(ExactKnowledge reference, long policyEpoch, MembershipRepository.SearchDocument document) {}
    record SearchPage(long sequence, long policyEpoch, List<MembershipRepository.SearchRow> documents) {}
    record HeadReceipt(String workspace, String channel, long sequence, long policyEpoch) {}
    record MembershipBatchInput(List<String> references) {}
    record MembershipBatchReceipt(long sequence, long policyEpoch, List<ExactKnowledge> members) {}
    record WithdrawalReceipt(ExactKnowledge reference, long policyEpoch) {}

    /** 失效消费者复核明确的撤回状态，回执只含精确引用及策略修订。 */
    @GetMapping(WITHDRAWAL)
    ResponseEntity<WithdrawalReceipt> withdrawal(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
                                                  @PathVariable String id, @PathVariable String version) {
        ExactKnowledge reference;
        try {
            reference = ExactKnowledge.parse(sequence, id, version);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    invalid instanceof ValidationException checked ? checked.getMessage() : null, invalid);
        }
        var result = useCase.withdrawal(identity(user), reference);
        requireVisible(result.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new WithdrawalReceipt(reference, result.policyEpoch()));
    }

    /** 权威库失联时不给出任何可当作成员确认使用的响应。 */
    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class})
    ResponseEntity<Void> authorityUnavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    static class Security {
        @Bean
        SecurityFilterChain authorityAccess(HttpSecurity http) throws Exception {
            return http.csrf(csrf -> csrf.disable())
                    .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                    .authorizeHttpRequests(request -> request
                            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                            .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/readiness").permitAll()
                            .requestMatchers(HttpMethod.GET, "/internal/v2/openapi").hasAuthority("SCOPE_openapi.read")
                            .requestMatchers(HttpMethod.GET, DOCUMENT, WITHDRAWAL).hasAuthority(PROJECTION_SCOPE)
                            .requestMatchers(HttpMethod.GET, "/internal/v2/knowledge/exploration-batches/events/**")
                                    .hasAuthority(PROJECTION_SCOPE)
                            .requestMatchers(HttpMethod.POST, "/internal/v2/knowledge/exploration-batches/events/**")
                                    .hasAuthority(PROJECTION_SCOPE)
                            .requestMatchers(HttpMethod.GET, DOCUMENTS).hasAuthority(REBUILD_SCOPE)
                            .requestMatchers(HttpMethod.GET, GraphAuthorityApi.TOPOLOGY).hasAuthority(GraphAuthorityApi.REBUILD_SCOPE)
                            .requestMatchers(HttpMethod.GET, HistoryAuthorityApi.OWNER, WorkspaceAccountApi.TEAM_MEMORY_ACCESS).access(
                                    AllAuthoritiesAuthorizationManager.hasAllAuthorities(READ_SCOPE, HistoryAuthorityApi.SCOPE))
                            .requestMatchers(HttpMethod.GET, WorkspaceAccountApi.SPACES).hasAuthority(READ_SCOPE)
                            .requestMatchers(HttpMethod.GET, WorkspaceAccountApi.PLANNING_LANE,
                                    PlanningEvidenceAuthorityApi.WORKSPACE_EVIDENCE, PlanningRecommendationAuthorityApi.WORKSPACE_INDEX,
                                    PlanningRecommendationAuthorityApi.WORKSPACE_CURRENT_INDEX).access(
                                    AllAuthoritiesAuthorizationManager.hasAllAuthorities(READ_SCOPE, WorkspaceAccountApi.PLANNING_SCOPE))
                            .requestMatchers(HttpMethod.GET, WorkspaceAccountApi.PLANNING_WRITE_LANE)
                                    .hasAuthority(WorkspaceAccountApi.PLANNING_WRITE_SCOPE)
                            .requestMatchers(HttpMethod.GET, WorkspaceAccountApi.READERS).hasAuthority(WorkspaceAccountApi.MANAGE_SCOPE)
                            .requestMatchers(HttpMethod.PUT, WorkspaceAccountApi.READERS).hasAuthority(WorkspaceAccountApi.MANAGE_SCOPE)
                            .requestMatchers(HttpMethod.GET, OrganizationAccountApi.PRODUCTION, OrganizationAccountApi.CONTENT_TASKS)
                                .access(AuthorizationManagers.anyOf(
                                    hasAuthority(IssuedDraftBaseApi.DRAFT_READ), hasAuthority(IssuedDraftBaseApi.DRAFT_WRITE)))
                            .requestMatchers(HttpMethod.PUT, OrganizationAccountApi.REGISTER).access(
                                    AllAuthoritiesAuthorizationManager.hasAllAuthorities(WorkspaceAccountApi.MANAGE_SCOPE,
                                            OrganizationAccountApi.REGISTRATION_SCOPE))
                            .requestMatchers(HttpMethod.GET, OrganizationAccountApi.ROLES, OrganizationAccountApi.REFERENCE_ROLES)
                                .hasAuthority(WorkspaceAccountApi.MANAGE_SCOPE)
                            .requestMatchers(HttpMethod.PUT, OrganizationAccountApi.ROLES, OrganizationAccountApi.REFERENCE_ROLES)
                                .hasAuthority(WorkspaceAccountApi.MANAGE_SCOPE)
                            .requestMatchers(HttpMethod.GET, ReviewReadApi.QUEUE, ReviewReadApi.DETAIL, ReviewReadApi.IMAGE, ReviewReadApi.HISTORY,
                                    GovernanceApi.FORMAL_REVIEW_PATH, ExplorationBatchApi.STATUS, ExplorationBatchApi.MANIFEST,
                                    ExplorationBatchApi.DELIVERY)
                                .hasAuthority(ReviewReadApi.SCOPE)
                            .requestMatchers(HttpMethod.GET, ROOT + "/**").hasAuthority(READ_SCOPE)
                            .requestMatchers(HttpMethod.POST, ROOT + "/*/paths/verify").hasAuthority(READ_SCOPE)
                            .requestMatchers(HttpMethod.POST, SystemPackApi.PATH).hasAuthority(READ_SCOPE)
                            .requestMatchers(HttpMethod.POST, GraphAuthorityApi.DETAIL).hasAuthority(READ_SCOPE)
                            .requestMatchers(HttpMethod.POST, AnswerAuthorityApi.PATH).access(
                                    AllAuthoritiesAuthorizationManager.hasAllAuthorities(READ_SCOPE, AnswerAuthorityApi.SCOPE))
                            .requestMatchers(HttpMethod.POST, HistoryAuthorityApi.VERIFY).access(
                                    AllAuthoritiesAuthorizationManager.hasAllAuthorities(READ_SCOPE, HistoryAuthorityApi.SCOPE))
                            .requestMatchers(HttpMethod.POST, MEMBER_BATCH).hasAuthority(READ_SCOPE)
                            .requestMatchers(HttpMethod.POST, McpSearchAuthorityApi.PATH, SearchFacetAuthorityApi.PATH).access(
                                    AllAuthoritiesAuthorizationManager.hasAllAuthorities(READ_SCOPE, "SCOPE_knowledge.search.read"))
                            .requestMatchers(HttpMethod.POST, IssuedDraftBaseApi.PATH).access(AuthorizationManagers.anyOf(
                                hasAuthority(IssuedDraftBaseApi.DRAFT_READ), hasAuthority(IssuedDraftBaseApi.DRAFT_WRITE)))
                            .requestMatchers(HttpMethod.POST, ContentTaskDeliveryApi.PATH).hasAuthority(IssuedDraftBaseApi.DRAFT_WRITE)
                            .requestMatchers(HttpMethod.POST, GovernanceApi.WITHDRAW_PATH, ExplorationBatchApi.WITHDRAW)
                                    .hasAuthority(GovernanceApi.WITHDRAW_SCOPE)
                            .requestMatchers(HttpMethod.POST, GovernanceApi.DECISION_PATH, GovernanceApi.FORMAL_REVIEW_PATH,
                                    ExplorationBatchApi.DECISION)
                                    .hasAuthority(GovernanceApi.DECISION_SCOPE)
                            .requestMatchers(HttpMethod.POST, GovernanceApi.FORMAL_COMPOSITION_PATH,
                                    ExplorationBatchApi.ROOT, ExplorationBatchApi.PREVIEW)
                                    .hasAuthority(ReviewIntakeApi.SUBMIT_SCOPE)
                            .requestMatchers(HttpMethod.POST, GovernanceApi.RELEASE_PATH, GovernanceApi.FORMAL_RELEASE_PATH,
                                    ExplorationBatchApi.REHEARSAL, ExplorationBatchApi.PREPARE, ExplorationBatchApi.PUBLISH,
                                    ExplorationBatchApi.RETRY)
                                    .hasAuthority(GovernanceApi.RELEASE_SCOPE)
                            .requestMatchers(HttpMethod.POST, ReviewIntakeApi.PATH).access(
                                    AllAuthoritiesAuthorizationManager.hasAllAuthorities(ReviewIntakeApi.SUBMIT_SCOPE, ReviewIntakeApi.DRAFT_SCOPE))
                            .anyRequest().denyAll())
                    .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))
                    .build();
        }
    }
}
