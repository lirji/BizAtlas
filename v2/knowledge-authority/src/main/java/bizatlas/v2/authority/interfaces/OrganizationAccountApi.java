package bizatlas.v2.authority.interfaces;

import java.util.UUID;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.BusinessHttpStatus;
import bizatlas.contract.error.ErrorCode;
import bizatlas.contract.error.SystemException;
import bizatlas.v2.authority.application.OrganizationAccounts;
import bizatlas.v2.authority.domain.WorkspaceAccountErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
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

/** 组织管理员在隔离 Authority 上登记已核对的外部主体并调整应用角色。 */
@RestController
class OrganizationAccountApi {
    static final String PRODUCTION = "/api/v2/identity/production/workspaces/{workspace}";
    static final String CONTENT_TASKS = PRODUCTION + "/content-tasks";
    static final String REGISTER = "/api/v2/account/teams/{workspace}/members";
    static final String ROLES = "/api/v2/account/teams/{workspace}/roles";
    static final String REFERENCE_ROLES = "/api/v2/account/reference/roles";
    static final String REGISTRATION_SCOPE = "SCOPE_identity.organization.manage";
    private static final String COMMAND = "Idempotency-Key";
    private final OrganizationAccounts accounts;
    private final boolean writesEnabled;

    OrganizationAccountApi(OrganizationAccounts accounts, @Value("${bizatlas.authority.governance.enabled:false}") boolean writesEnabled) {
        this.accounts = accounts;
        this.writesEnabled = writesEnabled;
    }

    /** 原调用者权限只允许确认本人、空间及当前策略修订。 */
    @GetMapping(PRODUCTION)
    ResponseEntity<OrganizationAccounts.EditorAccess> production(@AuthenticationPrincipal Jwt caller, @PathVariable String workspace) {
        return response(accounts.productionAccess(AuthorityApi.identity(caller), workspace, false));
    }

    /** 工作台任务权限与稿件正文权限分别查询，避免负责人因排期取得编辑资格。 */
    @GetMapping(CONTENT_TASKS)
    ResponseEntity<?> contentTasks(@AuthenticationPrincipal Jwt caller, @PathVariable String workspace,
                                   @RequestParam(defaultValue = "false") boolean includeDomains) {
        var subject = AuthorityApi.identity(caller);
        return includeDomains ? response(accounts.productionTaskAccess(subject, workspace))
                : response(accounts.productionAccess(subject, workspace, true));
    }

    @PutMapping(REGISTER)
    ResponseEntity<OrganizationAccounts.Receipt> register(@AuthenticationPrincipal Jwt caller, @PathVariable String workspace,
            @RequestHeader(COMMAND) String command, @RequestBody OrganizationAccounts.Registration input) {
        requireWrites();
        return response(accounts.register(AuthorityApi.identity(caller), workspace, command(command), input));
    }

    /** 浏览器发现能力时复用命令 scope，登记仍须独立身份运营资格。 */
    @GetMapping({ROLES, REFERENCE_ROLES})
    ResponseEntity<OrganizationAccounts.TeamRoles> roles(JwtAuthenticationToken caller, @PathVariable(required = false) String workspace,
            @RequestParam(required = false) String after) {
        boolean registrationScope = caller.getAuthorities().stream()
                .anyMatch(authority -> REGISTRATION_SCOPE.equals(authority.getAuthority()));
        return response(accounts.roles(AuthorityApi.identity(caller.getToken()), workspace, after, writesEnabled, registrationScope));
    }

    @PutMapping({ROLES, REFERENCE_ROLES})
    ResponseEntity<OrganizationAccounts.Receipt> role(@AuthenticationPrincipal Jwt caller, @PathVariable(required = false) String workspace,
            @RequestHeader(COMMAND) String command, @RequestBody OrganizationAccounts.Grant input) {
        requireWrites();
        return response(accounts.setRole(AuthorityApi.identity(caller), workspace, command(command), input));
    }

    private void requireWrites() {
        if (!writesEnabled) throw new BusinessException(WorkspaceAccountErrorCode.FORBIDDEN);
    }

    private static UUID command(String raw) {
        try {
            if (raw != null && raw.length() == 36) return UUID.fromString(raw);
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(WorkspaceAccountErrorCode.INVALID_REQUEST, null, invalid);
        }
        throw new BusinessException(WorkspaceAccountErrorCode.INVALID_REQUEST);
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ProblemDetail> conflict(BusinessException failure) { return problem(failure.error()); }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> invalid() { return problem(WorkspaceAccountErrorCode.INVALID_REQUEST); }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, SystemException.class})
    ResponseEntity<ProblemDetail> unavailable() { return problem(WorkspaceAccountErrorCode.UNAVAILABLE); }

    private static <T> ResponseEntity<T> response(T payload) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(payload);
    }

    private static ResponseEntity<ProblemDetail> problem(ErrorCode error) {
        var status = BusinessHttpStatus.resolve(error);
        var body = ProblemDetail.forStatus(status);
        body.setProperty("code", error.code());
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }
}
