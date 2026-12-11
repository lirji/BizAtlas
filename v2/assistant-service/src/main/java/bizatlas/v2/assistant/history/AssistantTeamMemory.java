package bizatlas.v2.assistant.history;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.regex.Pattern;

import bizatlas.v2.assistant.history.AssistantHistoryReads.Rejected;
import bizatlas.v2.assistant.history.AssistantHistoryReads.TeamProof;
import bizatlas.v2.assistant.history.AssistantPersonalMemory.Reference;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 分享只放行团队浏览当前私有记忆修订。私有记录仍是原文、有效期及删除的唯一权威。 */
final class AssistantTeamMemory {
    private static final Pattern WORKSPACE = Pattern.compile("[a-z][a-z0-9.-]{0,190}");
    private static final int PAGE_SIZE = 50;
    private final AssistantTeamMemorySql shares;
    private final AssistantPersonalMemory personal;
    private final AssistantHistoryReads authority;
    private final TransactionTemplate transaction;

    AssistantTeamMemory(AssistantTeamMemorySql shares, AssistantPersonalMemory personal, AssistantHistoryReads authority,
                        PlatformTransactionManager manager) {
        this.shares = shares;
        this.personal = personal;
        this.authority = authority;
        transaction = new TransactionTemplate(manager);
        transaction.setTimeout(5);
    }

    /** 每页请求复核当前成员资格，授权复核后再读取同一页以拒绝并发撤回或源修订更新。 */
    SharedMemoryPage list(String token, String workspace, String after) throws IOException, InterruptedException {
        var team = resolve(token, workspace);
        var rows = shares.visible(team.workspaceId(), after, PAGE_SIZE + 1);
        confirm(token, workspace, team);
        if (!rows.equals(shares.visible(team.workspaceId(), after, PAGE_SIZE + 1))) throw new Rejected(409);
        var entries = rows.stream().limit(PAGE_SIZE).map(row -> new SharedMemory(row.id(), row.sourceId(), row.sourceRevision(),
                row.category(), row.text(), row.sharedAt(), team.accountId() == row.accountId())).toList();
        return new SharedMemoryPage(entries, rows.size() > PAGE_SIZE ? entries.getLast().id() : null);
    }

    /** 仅由具备团队分享权的源记忆所有人精确授权。同 UUID 绑定一次，撤回后不会因旧命令复活。 */
    void share(String token, String workspace, String id, Reference source) throws IOException, InterruptedException {
        var team = resolve(token, workspace);
        if (!team.mayShare()) throw new Rejected(403);
        var personalOwner = authority.owner(token);
        var owner = personalOwner.owner();
        if (owner.accountId() != team.accountId() || personalOwner.epoch() != team.epoch()) throw new Rejected(409);
        transaction.executeWithoutResult(status -> {
            // 先锁精确个人记录再写指针，让并发删除、修改和分享顺序由数据库决定。
            personal.requireCurrentForSave(owner, source);
            shares.create(team.workspaceId(), id, owner, source);
            var stored = shares.lock(team.workspaceId(), id);
            if (stored == null || stored.revoked() || stored.sourceSpaceId() != owner.spaceId()
                    || stored.sourceAccountId() != owner.accountId() || !source.id().equals(stored.sourceId())
                    || source.revision() != stored.sourceRevision()) {
                throw new Rejected(409);
            }
            // 行锁可能在授权撤销之后才取得。提交前进行唯一一次有界复核，失败时连同分享回滚。
            confirmBeforeCommit(token, workspace, team);
        });
    }

    /** 原分享者在仍有团队访问权时可撤回自己的指针。降为只读成员时仍可撤回。 */
    void revoke(String token, String workspace, String id) throws IOException, InterruptedException {
        var team = resolve(token, workspace);
        confirm(token, workspace, team);
        transaction.executeWithoutResult(status -> {
            var stored = shares.lock(team.workspaceId(), id);
            if (stored == null || stored.sourceAccountId() != team.accountId()) throw new Rejected(404);
            if (!stored.revoked() && shares.revoke(team.workspaceId(), id) != 1) throw new Rejected(409);
        });
    }

    private TeamProof resolve(String token, String workspace) throws IOException, InterruptedException {
        if (!WORKSPACE.matcher(workspace).matches()) throw new Rejected(400);
        return authority.team(token, workspace);
    }

    private void confirm(String token, String workspace, TeamProof proof) throws IOException, InterruptedException {
        if (!proof.equals(authority.team(token, workspace))) throw new Rejected(409);
    }

    private void confirmBeforeCommit(String token, String workspace, TeamProof proof) {
        try {
            confirm(token, workspace, proof);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Rejected(503);
        } catch (IOException unavailable) {
            throw new Rejected(503);
        }
    }

    /** 源标识允许在团队内追溯精确分享，无需返回内部账号主键。 */
    record SharedMemory(String id, String sourceId, long sourceRevision, String category, String text, LocalDateTime sharedAt,
                        boolean ownShare) {}

    record SharedMemoryPage(List<SharedMemory> entries, String nextAfter) {}
}
