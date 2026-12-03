package bizatlas.v2.planning.application;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.planning.ProjectEvidenceErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 保留项目所有权及工作空间门禁，读影子中的同版修订和操作上下文。 */
@Service
public class ProjectReads {
    private static final String REFERENCE = "reference";
    private static final String EXPLORE = "EXPLORE";
    private final ProjectReadStore store;
    private final ProjectKnowledgeEvidence knowledge;
    private final TransactionTemplate transaction;

    public ProjectReads(ProjectReadStore store, ProjectKnowledgeEvidence knowledge, PlatformTransactionManager manager) {
        this.store = store;
        this.knowledge = knowledge;
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setReadOnly(true);
        transaction.setTimeout(6);
    }

    /** 按同一权限快照查项目，即使列表为空也要确认调用者的空间权限。 */
    public Read<List<ProjectReadStore.Project>> list(String issuer, String subject, String bearer, String workspace) {
        var found = read(issuer, subject, workspace, scope -> new Scoped<>(scope, store.projects(scope)));
        if (found.decision() != Decision.FOUND) return new Read<>(found.decision(), null);
        var selected = found.value();
        if (!referenceScope(selected.scope())) requireLane(selected.scope(), bearer, null);
        return new Read<>(Decision.FOUND, selected.value());
    }

    /** 旧修订精确区分缺失和已登记的项目。 */
    public Read<ProjectReadStore.Revision> revision(String issuer, String subject, String bearer, String workspace,
            String key, int revision) {
        return project(issuer, subject, bearer, workspace, key, revision, false);
    }

    /** 来源和推荐仍只使用参考空间索引。其他空间需要自身的精确发行及授权来源。 */
    public Read<ProjectReadStore.Revision> referenceRevision(String issuer, String subject, String bearer, String workspace,
            String key, int revision) {
        return project(issuer, subject, bearer, workspace, key, revision, true);
    }

    /** 推荐尚无项目可查，以实际解析的空间复核其拟用发行。 */
    public Read<Boolean> referenceAccess(String issuer, String subject, String bearer, String workspace, long release) {
        var found = read(issuer, subject, workspace, Function.identity());
        if (found.decision() != Decision.FOUND) return new Read<>(found.decision(), null);
        var scope = found.value();
        boolean reference = referenceScope(scope);
        if (!reference) requireLane(scope, bearer, release);
        return new Read<>(Decision.FOUND, reference);
    }

    private Read<ProjectReadStore.Revision> project(String issuer, String subject, String bearer, String workspace,
            String key, int revision, boolean referenceEvidence) {
        var read = read(issuer, subject, workspace, scope -> new Scoped<>(scope, store.revision(scope, key, revision)));
        if (read.decision() != Decision.FOUND) return new Read<>(read.decision(), null);
        var selected = read.value();
        var found = selected.value();
        if (!referenceScope(selected.scope())) {
            requireLane(selected.scope(), bearer, found == null ? null : found.release());
            if (referenceEvidence && found != null) throw new BusinessException(ProjectEvidenceErrorCode.EVIDENCE_SCOPE_UNAVAILABLE);
        }
        return found == null ? new Read<>(Decision.MISSING, null) : new Read<>(Decision.FOUND, found);
    }

    private static boolean referenceScope(ProjectReadStore.Scope scope) {
        return REFERENCE.equals(scope.workspaceKey());
    }

    /** 远程复核在本库事务结束后执行。用稳定键交叉确认两库绑定，防止影子权限或账号串用。 */
    private void requireLane(ProjectReadStore.Scope scope, String bearer, Long release) {
        var confirmed = knowledge.lane(bearer, scope.workspaceKey(), release);
        if (confirmed == null || !scope.workspaceKey().equals(confirmed.workspace())
                || !EXPLORE.equals(confirmed.channel()) || !Objects.equals(confirmed.release(), release)
                || confirmed.policyEpoch() < 1) {
            throw new BusinessException(ProjectWrites.Reason.UNAVAILABLE);
        }
        if (!scope.accountLogin().equals(confirmed.account())) throw new BusinessException(ProjectWrites.Reason.FORBIDDEN);
    }

    private <T> Read<T> read(String issuer, String subject, String workspace, Function<ProjectReadStore.Scope, T> query) {
        if (issuer == null || subject == null || issuer.isBlank() || subject.isBlank()) {
            return new Read<>(Decision.FORBIDDEN, null);
        }
        byte[] issuingBytes = issuer.getBytes(StandardCharsets.UTF_8);
        byte[] subjectBytes = subject.getBytes(StandardCharsets.UTF_8);
        if (issuingBytes.length > 512 || subjectBytes.length > 255) {
            return new Read<>(Decision.FORBIDDEN, null);
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            var checked = Objects.requireNonNull(transaction.execute(status -> {
                long epoch = store.snapshotEpoch();
                var scope = store.resolve(issuingBytes, subjectBytes, workspace);
                T value = scope == null ? null : query.apply(scope);
                Decision decision = scope == null ? Decision.FORBIDDEN : value == null ? Decision.MISSING : Decision.FOUND;
                return new Checked<>(new Read<>(decision, value), epoch == store.currentEpoch());
            }));
            if (checked.current()) {
                return checked.read();
            }
        }
        return new Read<>(Decision.UNAVAILABLE, null);
    }

    public enum Decision { FOUND, MISSING, FORBIDDEN, UNAVAILABLE }
    public record Read<T>(Decision decision, T value) {}
    private record Scoped<T>(ProjectReadStore.Scope scope, T value) {}
    private record Checked<T>(Read<T> read, boolean current) {}
}
