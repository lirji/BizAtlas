package bizatlas.v2.authority.application;

import static bizatlas.v2.authority.domain.WorkspaceAccountErrorCode.*;
import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.SystemException;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 当前团队管理员与独立的身份运营范围共同限制建档，应用角色不修改身份服务的令牌。 */
@Service
public class OrganizationAccounts {
    private static final Pattern SPACE = Pattern.compile("[a-z][a-z0-9.-]{0,190}");
    private static final Pattern LOGIN = Pattern.compile("[a-z0-9][a-z0-9._@-]{0,190}");
    private static final String ALL_DOMAINS = "*";
    private static final String REGISTER = "ORGANIZATION_ACCOUNT_REGISTER";
    private static final String GRANT = "ORGANIZATION_ROLE_SET";
    private static final int PAGE_SIZE = 50;
    private static final int MAX_TASK_DOMAINS = 256;
    private final OrganizationAccountStore store;
    private final WorkspaceAccountStore policy;
    private final GovernanceRepository governance;

    OrganizationAccounts(OrganizationAccountStore store, WorkspaceAccountStore policy, GovernanceRepository governance) {
        this.store = store;
        this.policy = policy;
        this.governance = governance;
    }

    /** 授权发生在业务操作前，当前策略共享锁保证回执与成员关系属于同一修订。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public EditorAccess productionAccess(IdentitySubject caller, String workspace, boolean contentTasks) {
        requireSpace(workspace);
        long epoch = policy.currentEpoch();
        String account = store.productionEditor(caller.issuer().getBytes(UTF_8), caller.value().getBytes(UTF_8), workspace, contentTasks);
        if (account == null) throw new BusinessException(WORKSPACE_FORBIDDEN);
        return new EditorAccess(workspace, account, epoch);
    }

    /** 新版工作台显式请求带领域的回执，旧版继续获得原有的全域检查结果。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TaskAccess productionTaskAccess(IdentitySubject caller, String workspace) {
        requireSpace(workspace);
        long epoch = policy.currentEpoch();
        byte[] issuer = caller.issuer().getBytes(UTF_8);
        byte[] subject = caller.value().getBytes(UTF_8);
        String global = store.productionEditor(issuer, subject, workspace, true);
        if (global != null) return new TaskAccess(workspace, global, epoch, List.of(ALL_DOMAINS));
        var grants = store.productionTaskDomains(issuer, subject, workspace, MAX_TASK_DOMAINS + 1);
        if (grants.isEmpty()) throw new BusinessException(WORKSPACE_FORBIDDEN);
        if (grants.size() > MAX_TASK_DOMAINS) throw new SystemException(UNAVAILABLE);
        return new TaskAccess(workspace, grants.getFirst().account(), epoch,
                grants.stream().map(OrganizationAccountStore.TaskDomain::domain).toList());
    }

    /** 团队与参考空间使用各自管理权限，列表和授权判断绑定同一策略修订。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TeamRoles roles(IdentitySubject caller, String workspace, String after, boolean writes, boolean registrationScope) {
        boolean reference = workspace == null;
        if (reference) workspace = ExactKnowledge.WORKSPACE;
        requireSpace(workspace);
        var cursor = RoleCursor.parse(after);
        long epoch = policy.currentEpoch();
        var actor = administrator(caller, workspace, reference);
        var rows = store.roles(actor.workspaceId(), cursor, PAGE_SIZE + 1, reference);
        var visible = rows.stream().limit(PAGE_SIZE).map(row -> new Assignment(row.login(), row.role(), row.domain(),
                writes && (row.accountId() != actor.accountId() || !Role.ADMIN.code().equals(row.role())))).toList();
        var next = rows.size() > PAGE_SIZE ? RoleCursor.after(rows.get(PAGE_SIZE - 1)) : null;
        boolean canRegister = !reference && writes && registrationScope && governance.administrator(caller) != null;
        return new TeamRoles(visible, next, writes, canRegister, epoch);
    }

    /** 只登记已由身份运营员核对的同一发行者主体。已有绑定不会被改给其他账号或人员。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Receipt register(IdentitySubject caller, String workspace, UUID command, Registration input) {
        requireSpace(workspace);
        if (command == null || input == null || input.login() == null || !LOGIN.matcher(input.login()).matches()
                || invalidIdentifier(input.person(), 191) || invalidIdentifier(input.subject(), 255)) {
            throw new BusinessException(INVALID_REQUEST);
        }
        long epoch = governance.lockPolicy();
        var actor = administrator(caller, workspace, false);
        // 参考空间管理员 + 独立运营 scope 才可建立全局账号，同团队管理权限仍须有效。
        if (governance.administrator(caller) == null) throw new BusinessException(FORBIDDEN);
        var role = Role.READER;
        byte[] hash = digest(List.of(input.login(), input.person(), input.subject()));
        var replay = replay(actor, REGISTER, command, hash, workspace, input.login(), role, ALL_DOMAINS, true);
        if (replay != null) return replay;
        byte[] issuer = caller.issuer().getBytes(UTF_8);
        byte[] subject = input.subject().getBytes(UTF_8);
        var existing = store.member(input.login());
        var binding = store.binding(issuer, subject);
        if (existing != null && (binding == null || !binding.active() || !existing.active()
                || existing.id() != binding.accountId() || !input.person().equals(existing.person()))) {
            throw new BusinessException(CONFLICT);
        }
        if (existing == null) {
            if (binding != null) throw new BusinessException(CONFLICT);
            requireOne(store.create(input.login(), input.person()));
            existing = store.member(input.login());
            if (existing == null) throw new SystemException(UNAVAILABLE);
            requireOne(store.bind(issuer, subject, existing.id()));
        }
        boolean grantedNow = !store.hasRole(actor.workspaceId(), existing.id(), role.code(), ALL_DOMAINS);
        if (grantedNow) requireOne(store.grant(actor.workspaceId(), existing.id(), role.code(), ALL_DOMAINS));
        return record(actor, REGISTER, command, hash, workspace, input.login(), role, ALL_DOMAINS, true, grantedNow, epoch);
    }

    /** 只有治理职责支持精确领域，管理员、编辑和读者资格按全空间生效。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Receipt setRole(IdentitySubject caller, String workspace, UUID command, Grant input) {
        boolean reference = workspace == null;
        if (reference) workspace = ExactKnowledge.WORKSPACE;
        requireSpace(workspace);
        if (command == null || input == null || input.login() == null || !LOGIN.matcher(input.login()).matches()
                || input.role() == null || input.domain() == null || input.granted() == null
                || (!ALL_DOMAINS.equals(input.domain()) && !SPACE.matcher(input.domain()).matches())
                || (input.role() == Role.ADMIN && !ALL_DOMAINS.equals(input.domain()))
                || (reference && !input.role().isGovernanceDuty())) {
            throw new BusinessException(INVALID_REQUEST);
        }
        long epoch = governance.lockPolicy();
        var actor = administrator(caller, workspace, reference);
        byte[] hash = digest(List.of(input.login(), input.role().code(), input.domain(), input.granted().toString()));
        var replay = replay(actor, GRANT, command, hash, workspace, input.login(), input.role(), input.domain(), input.granted());
        if (replay != null) return replay;
        var target = store.member(input.login());
        if (target == null || (input.granted() && (!target.active() || !store.hasBinding(caller.issuer().getBytes(UTF_8), target.id())))) {
            throw new BusinessException(READER_NOT_FOUND);
        }
        if (actor.accountId() == target.id() && input.role() == Role.ADMIN) throw new BusinessException(FORBIDDEN);
        // 保留历史命令重放和撤销。新增带领域的授权必须对应实际可执行的治理职责。
        if (input.granted() && !ALL_DOMAINS.equals(input.domain())
                && (!input.role().isGovernanceDuty() || !store.hasDomain(actor.workspaceId(), input.domain()))) {
            throw new BusinessException(INVALID_REQUEST);
        }
        boolean changed = store.hasRole(actor.workspaceId(), target.id(), input.role().code(), input.domain()) != input.granted();
        if (changed) {
            int rows = input.granted() ? store.grant(actor.workspaceId(), target.id(), input.role().code(), input.domain())
                    : store.revoke(actor.workspaceId(), target.id(), input.role().code(), input.domain());
            requireOne(rows);
        }
        return record(actor, GRANT, command, hash, workspace, input.login(), input.role(), input.domain(), input.granted(), changed, epoch);
    }

    private OrganizationAccountStore.Actor administrator(IdentitySubject caller, String workspace, boolean reference) {
        var actor = store.workspaceAdmin(caller.issuer().getBytes(UTF_8), caller.value().getBytes(UTF_8), workspace, reference);
        if (actor == null) throw new BusinessException(WORKSPACE_FORBIDDEN);
        return actor;
    }

    private Receipt replay(OrganizationAccountStore.Actor actor, String action, UUID command, byte[] hash,
                           String workspace, String login, Role role, String domain, boolean granted) {
        var original = store.command(actor, action, command.toString());
        if (original == null) return null;
        if (!MessageDigest.isEqual(original.requestSha(), hash)) throw new BusinessException(CONFLICT);
        return new Receipt(workspace, login, role, domain, granted, original.changed(), original.policyEpoch());
    }

    private Receipt record(OrganizationAccountStore.Actor actor, String action, UUID command, byte[] hash,
                           String workspace, String login, Role role, String domain, boolean granted, boolean changed, long epoch) {
        if (changed) requireOne(policy.advancePolicy());
        var receipt = new Receipt(workspace, login, role, domain, granted, changed, changed ? epoch + 1 : epoch);
        requireOne(store.audit(actor, action, command.toString(), hash, receipt));
        return receipt;
    }

    private static boolean invalidIdentifier(String value, int limit) {
        return value == null || value.isBlank() || value.getBytes(UTF_8).length > limit
                || value.codePoints().anyMatch(Character::isISOControl);
    }

    private static void requireSpace(String workspace) {
        if (workspace == null || !SPACE.matcher(workspace).matches()) throw new BusinessException(INVALID_REQUEST);
    }

    private static byte[] digest(List<String> parts) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(String.join("\n", parts).getBytes(UTF_8));
        } catch (NoSuchAlgorithmException failure) {
            throw new SystemException(UNAVAILABLE, null, failure);
        }
    }

    private static void requireOne(int rows) {
        if (rows != 1) throw new SystemException(UNAVAILABLE);
    }

    /** 稳定编码总是由显式值决定，独立审核仍按人员键判断。 */
    public enum Role {
        ADMIN("ADMIN"), READER("READER"), EDITOR("EDITOR"), CONTENT_OWNER("CONTENT_OWNER"),
        REVIEWER("REVIEWER"), PUBLISHER("PUBLISHER");

        private final String code;

        Role(String code) { this.code = code; }

        @com.fasterxml.jackson.annotation.JsonValue public String code() { return code; }

        boolean isGovernanceDuty() { return this == CONTENT_OWNER || this == REVIEWER || this == PUBLISHER; }
    }

    /** 使用现有授权主键作为翻页顺序，避免同账号跨页时丢失领域角色。 */
    public record RoleCursor(long accountId, String role, String domain) {
        static RoleCursor parse(String raw) {
            if (raw == null) return null;
            String[] parts = raw.split("\\|", 3);
            if (parts.length != 3 || parts[0].length() > 19
                    || invalidIdentifier(parts[1], 40) || invalidIdentifier(parts[2], 764)) {
                throw new BusinessException(INVALID_REQUEST);
            }
            try {
                long id = Long.parseLong(parts[0]);
                if (id > 0) return new RoleCursor(id, parts[1], parts[2]);
            } catch (NumberFormatException invalid) {
                throw new BusinessException(INVALID_REQUEST, null, invalid);
            }
            throw new BusinessException(INVALID_REQUEST);
        }

        static String after(OrganizationAccountStore.RoleRow row) {
            return row.accountId() + "|" + row.role() + "|" + row.domain();
        }
    }

    public record TeamRoles(List<Assignment> assignments, String nextAfter, boolean canChangeRoles,
                            boolean canRegister, long policyEpoch) {}
    public record Assignment(String login, String role, String domain, boolean canRevoke) {}

    public record EditorAccess(String workspace, String account, long policyEpoch) {}
    public record TaskAccess(String workspace, String account, long policyEpoch, List<String> domains) {}
    public record Registration(String login, String person, String subject) {}
    public record Grant(String login, Role role, String domain, Boolean granted) {}
    public record Receipt(String workspace, String login, Role role, String domain, boolean granted,
                          boolean changed, long policyEpoch) {}
}
