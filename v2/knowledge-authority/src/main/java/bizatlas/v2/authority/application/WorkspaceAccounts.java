package bizatlas.v2.authority.application;

import static bizatlas.v2.authority.domain.WorkspaceAccountErrorCode.*;
import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.UUID;
import java.util.function.LongFunction;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.SystemException;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 根据真实身份绑定提供空间目录，并用与知识披露相同的策略栅栏改变参考读者授权。 */
@Service
public class WorkspaceAccounts {
    private static final int PAGE_SIZE = 50;
    private static final int MAX_KEY_LENGTH = 191;
    private static final Pattern WORKSPACE_KEY = Pattern.compile("[a-z][a-z0-9.-]{0,190}");
    private final WorkspaceAccountStore store;
    private final GovernanceRepository governance;
    private final VerifyMembership policy;

    public WorkspaceAccounts(WorkspaceAccountStore store, GovernanceRepository governance, VerifyMembership policy) {
        this.store = store;
        this.governance = governance;
        this.policy = policy;
    }

    /** 只返回本人及可见空间，绑定存在但没有授权空间时返回空页。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AccountSpaces profile(IdentitySubject subject, String after, boolean readerScope) {
        String cursor = cursor(after);
        store.currentEpoch();
        var account = store.boundAccount(subject);
        if (account == null) throw new BusinessException(UNBOUND);
        var spaces = store.spaces(account.id(), cursor, PAGE_SIZE + 1);
        boolean manage = readerScope && governance.administrator(subject) != null;
        return new AccountSpaces(account.login(), firstPage(spaces),
                spaces.size() > PAGE_SIZE ? spaces.get(PAGE_SIZE - 1).key() : null, manage, readerScope);
    }

    /** 项目归属可单独复核；指定序号时只接受该工作空间自己的探索清单。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ProjectLane planningLane(IdentitySubject subject, String workspace, String sequence) {
        requireWorkspace(workspace);
        Long release = null;
        if (sequence != null) {
            try {
                release = ExactKnowledge.parseNumber(sequence);
            } catch (IllegalArgumentException failure) {
                throw new BusinessException(INVALID_REQUEST, INVALID_REQUEST.message(), failure);
            }
        }
        long epoch = store.currentEpoch();
        var lane = store.planningLane(subject, workspace, release);
        if (lane == null) throw new BusinessException(WORKSPACE_FORBIDDEN);
        if (release != null && !release.equals(lane.release())) throw new BusinessException(EXPLORE_RELEASE_NOT_FOUND);
        return new ProjectLane(lane.workspace(), lane.account(), ExactKnowledge.CHANNEL, lane.release(), epoch);
    }

    /** 规划证据及推荐只使用该空间自身的授权及发行，结束前复核包括撤回在内的同一策略修订。 */
    <T> VerifyMembership.Read<T> protectPlanning(IdentitySubject subject, String workspace, long release, Supplier<T> load) {
        requireWorkspace(workspace);
        return policy.protect(() -> store.planningLane(subject, workspace, null) != null, () -> {
            var lane = store.planningLane(subject, workspace, release);
            return lane != null && Long.valueOf(release).equals(lane.release()) ? load.get() : null;
        });
    }

    /** 在同一政策读事务内返回团队成员回执，个人和参考空间不能接收此类分享。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TeamMemoryAccess teamMemoryAccess(IdentitySubject subject, String workspace) {
        requireWorkspace(workspace);
        long epoch = store.currentEpoch();
        var member = store.teamMemoryMember(subject, workspace);
        if (member == null) throw new BusinessException(WORKSPACE_FORBIDDEN);
        return new TeamMemoryAccess(workspace, member.workspaceId(), member.accountId(), epoch, member.mayShare());
    }

    /** 最新选型目录只从所属空间的探索发行头解析，读到的序号随目录一起冻结。 */
    <T> VerifyMembership.Read<T> protectPlanningHead(IdentitySubject subject, String workspace, LongFunction<T> load) {
        requireWorkspace(workspace);
        return policy.protect(() -> store.planningLane(subject, workspace, null) != null, () -> {
            Long release = store.planningHead(workspace);
            return release == null ? null : load.apply(release);
        });
    }

    private static void requireWorkspace(String workspace) {
        if (workspace == null || !WORKSPACE_KEY.matcher(workspace).matches()) throw new BusinessException(INVALID_REQUEST);
    }

    /** 只给已绑定且当前有参考空间管理权的人员显示现有全空间读者。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Readers readers(IdentitySubject subject, String after) {
        String cursor = cursor(after);
        long epoch = store.currentEpoch();
        var actor = administrator(subject);
        var readers = store.readers(actor.workspaceId(), cursor, PAGE_SIZE + 1);
        return new Readers(firstPage(readers), readers.size() > PAGE_SIZE ? readers.get(PAGE_SIZE - 1) : null, epoch);
    }

    /** 同键重放恢复审计结果。新命令只在当前业务状态改变时推进策略修订。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ReaderChange setReader(IdentitySubject subject, UUID commandKey, String login, Boolean granted) {
        if (commandKey == null || granted == null || login == null || login.isBlank()) {
            throw new BusinessException(INVALID_REQUEST);
        }
        String targetLogin = cursor(login.strip());
        String key = commandKey.toString();
        byte[] digest = digest(targetLogin, granted);
        // 先锁共同策略行，再复核操作者与目标。失权的操作者也不能读出旧命令回执。
        long epoch = governance.lockPolicy();
        var actor = administrator(subject);
        var previous = store.previous(actor, key);
        if (previous != null) {
            if (!MessageDigest.isEqual(previous.requestSha(), digest)) throw new BusinessException(CONFLICT);
            return new ReaderChange(targetLogin, previous.granted(), previous.changed(), previous.policyEpoch());
        }
        var target = store.readerTarget(actor, subject.issuer(), targetLogin);
        if (target == null || target.administrator() || target.accountId() == actor.accountId()
                || (granted && !target.grantable()) || (!target.grantable() && !target.reader())) {
            throw new BusinessException(READER_NOT_FOUND);
        }
        boolean changed = target.reader() != granted;
        if (changed) {
            int updated = granted ? store.grantReader(actor.workspaceId(), target.accountId())
                    : store.revokeReader(actor.workspaceId(), target.accountId());
            if (updated != 1 || store.advancePolicy() != 1) throw new SystemException(UNAVAILABLE);
            epoch++;
        }
        var receipt = new ReaderChange(targetLogin, granted, changed, epoch);
        if (store.audit(actor, key, digest, receipt) != 1) throw new SystemException(UNAVAILABLE);
        return receipt;
    }

    private Administrator administrator(IdentitySubject subject) {
        var actor = governance.administrator(subject);
        if (actor == null) throw new BusinessException(FORBIDDEN);
        return actor;
    }

    private static String cursor(String value) {
        if (value != null && (value.isBlank() || value.codePointCount(0, value.length()) > MAX_KEY_LENGTH
                || value.codePoints().anyMatch(Character::isISOControl))) {
            throw new BusinessException(INVALID_REQUEST);
        }
        return value;
    }

    private static <T> List<T> firstPage(List<T> rows) {
        return List.copyOf(rows.subList(0, Math.min(PAGE_SIZE, rows.size())));
    }

    private static byte[] digest(String login, boolean granted) {
        try {
            return MessageDigest.getInstance("SHA-256").digest((login + "\n" + granted).getBytes(UTF_8));
        } catch (NoSuchAlgorithmException error) {
            throw new SystemException(UNAVAILABLE, UNAVAILABLE.message(), error);
        }
    }

    public record Space(String key, String name, String type, String role, boolean taskAccess, boolean reviewAccess) {}
    public record AccountSpaces(String login, List<Space> spaces, String nextAfter,
                                boolean canManageReferenceReaders, boolean canManageTeamRoles) {}
    public record ProjectLane(String workspace, String account, String channel, Long release, long policyEpoch) {}
    public record TeamMemoryAccess(String workspace, long workspaceId, long accountId, long policyEpoch, boolean mayShare) {}
    public record Readers(List<String> logins, String nextAfter, long policyEpoch) {}
    public record ReaderChange(String login, boolean granted, boolean changed, long policyEpoch) {}
}
