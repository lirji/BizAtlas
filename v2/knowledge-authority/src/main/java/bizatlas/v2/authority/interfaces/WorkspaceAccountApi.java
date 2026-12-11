package bizatlas.v2.authority.interfaces;

import java.util.List;
import java.util.UUID;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.BusinessHttpStatus;
import bizatlas.contract.error.ErrorCode;
import bizatlas.contract.error.SystemException;
import bizatlas.v2.authority.application.ReadPlanningEvidence;
import bizatlas.v2.authority.application.VerifyMembership.Decision;
import bizatlas.v2.authority.application.WorkspaceAccounts;
import bizatlas.v2.authority.domain.WorkspaceAccountErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 本人目录和参考空间读者接口。当前令牌只提供认证主体和调用范围。 */
@RestController
class WorkspaceAccountApi {
    static final String SPACES = "/api/v2/account/workspaces";
    static final String TEAM_MEMORY_ACCESS = "/internal/v2/identity/teams/{workspace}/assistant-memory";
    static final String READERS = "/api/v2/account/reference/readers";
    static final String PLANNING_WORKSPACE = "/api/v2/knowledge/planning/workspaces/{workspace}";
    static final String PLANNING_LANE = PLANNING_WORKSPACE + "/lane";
    static final String PLANNING_WRITE_LANE = PLANNING_LANE + "/write";
    static final String PLANNING_SCOPE = "SCOPE_planning.read";
    static final String PLANNING_WRITE_SCOPE = "SCOPE_planning.write";
    static final String MANAGE_SCOPE = "SCOPE_identity.workspace.manage";
    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceAccountApi.class);
    private final WorkspaceAccounts accounts;
    private final ReadPlanningEvidence evidence;

    WorkspaceAccountApi(WorkspaceAccounts accounts, ReadPlanningEvidence evidence) {
        this.accounts = accounts;
        this.evidence = evidence;
    }

    /** 本人目录允许当前没有知识空间成员资格的已绑定账号读空结果。 */
    @GetMapping(SPACES)
    ResponseEntity<WorkspaceAccounts.AccountSpaces> profile(JwtAuthenticationToken caller, @RequestParam(required = false) String after) {
        boolean mayInvoke = caller.getAuthorities().stream().anyMatch(authority -> MANAGE_SCOPE.equals(authority.getAuthority()));
        return privateResponse(accounts.profile(AuthorityApi.identity(caller.getToken()), after, mayInvoke));
    }

    /** Assistant 仅使用当前请求凭据确认指定团队，回执不复用其他空间的角色。 */
    @GetMapping(TEAM_MEMORY_ACCESS)
    ResponseEntity<WorkspaceAccounts.TeamMemoryAccess> teamMemoryAccess(JwtAuthenticationToken caller, @PathVariable String workspace) {
        return privateResponse(accounts.teamMemoryAccess(AuthorityApi.identity(caller.getToken()), workspace));
    }

    /** 权威工作空间归属与精确探索发行，仅返回规划跨服务复核所需的字段。 */
    @GetMapping(PLANNING_LANE)
    ResponseEntity<WorkspaceAccounts.ProjectLane> planningLane(JwtAuthenticationToken caller, @PathVariable String workspace,
            @RequestParam(required = false) String release) {
        return privateResponse(accounts.planningLane(AuthorityApi.identity(caller.getToken()), workspace, release));
    }

    /** 规划写入和命令重放沿用同一空间及发行复核，调用范围由写入令牌决定。 */
    @GetMapping(PLANNING_WRITE_LANE)
    ResponseEntity<WorkspaceAccounts.ProjectLane> planningWriteLane(JwtAuthenticationToken caller, @PathVariable String workspace,
            @RequestParam(required = false) String release, @RequestParam(name = "system", required = false) List<String> systems) {
        var subject = AuthorityApi.identity(caller.getToken());
        var lane = accounts.planningLane(subject, workspace, release);
        if (systems != null && !systems.isEmpty()) {
            if (lane.release() == null) throw new BusinessException(WorkspaceAccountErrorCode.INVALID_REQUEST);
            var selected = PlanningEvidenceAuthorityApi.selections(systems);
            var result = evidence.readWorkspace(subject, lane.workspace(), lane.release(), selected);
            if (result.decision() == Decision.FORBIDDEN) throw new BusinessException(WorkspaceAccountErrorCode.WORKSPACE_FORBIDDEN);
            if (result.decision() == Decision.UNAVAILABLE || result.policyEpoch() != lane.policyEpoch()) {
                throw new SystemException(WorkspaceAccountErrorCode.UNAVAILABLE);
            }
            if (result.value() == null || result.value().size() != selected.size()) {
                throw new BusinessException(WorkspaceAccountErrorCode.PLANNING_SYSTEM_UNAVAILABLE);
            }
        }
        return privateResponse(lane);
    }

    /** 管理范围在 Authority 核验，同一个账号在其他空间的角色不参与授权。 */
    @GetMapping(READERS)
    ResponseEntity<WorkspaceAccounts.Readers> readers(JwtAuthenticationToken caller, @RequestParam(required = false) String after) {
        return privateResponse(accounts.readers(AuthorityApi.identity(caller.getToken()), after));
    }

    /** 仅设置现有账号的参考空间读者资格。重试使用原请求键。 */
    @PutMapping(path = READERS, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<WorkspaceAccounts.ReaderChange> setReader(JwtAuthenticationToken caller, @RequestBody ReaderInput input,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String key) {
        return privateResponse(accounts.setReader(AuthorityApi.identity(caller.getToken()), commandKey(key), input.login(), input.granted()));
    }

    private static UUID commandKey(String raw) {
        if (raw == null || raw.length() != 36) throw new BusinessException(WorkspaceAccountErrorCode.INVALID_REQUEST);
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException failure) {
            throw new BusinessException(WorkspaceAccountErrorCode.INVALID_REQUEST, WorkspaceAccountErrorCode.INVALID_REQUEST.message(), failure);
        }
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ProblemDetail> rejected(BusinessException failure) {
        return problem(failure.error());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> malformed() {
        return problem(WorkspaceAccountErrorCode.INVALID_REQUEST);
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, SystemException.class})
    ResponseEntity<ProblemDetail> unavailable(RuntimeException failure) {
        LOGGER.warn("读取账号或更新参考读者失败, failure={}", failure.getClass().getSimpleName());
        return problem(WorkspaceAccountErrorCode.UNAVAILABLE);
    }

    private static <T> ResponseEntity<T> privateResponse(T result) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    private static ResponseEntity<ProblemDetail> problem(ErrorCode error) {
        HttpStatusCode status = HttpStatusCode.valueOf(BusinessHttpStatus.resolve(error));
        var body = ProblemDetail.forStatusAndDetail(status, error.message());
        body.setProperty("code", error.code());
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }

    record ReaderInput(String login, Boolean granted) {}
}
