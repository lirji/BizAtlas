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
    private final ProjectReadStore store;
    private final TransactionTemplate transaction;

    public ProjectReads(ProjectReadStore store, PlatformTransactionManager manager) {
        this.store = store;
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setReadOnly(true);
        transaction.setTimeout(6);
    }

    /** 按同一权限快照查项目，即使列表为空也要确认调用者的空间权限。 */
    public Read<List<ProjectReadStore.Project>> list(String issuer, String subject, String workspace) {
        return read(issuer, subject, workspace, store::projects);
    }

    /** 旧修订精确区分缺失和已登记的项目。 */
    public Read<ProjectReadStore.Revision> revision(String issuer, String subject, String workspace, String key, int revision) {
        return read(issuer, subject, workspace, scope -> store.revision(scope, key, revision));
    }

    /** 当前知识权威仅持有参考空间，禁止用相同序号的其他空间项目引用其发行。 */
    public Read<ProjectReadStore.Revision> referenceRevision(String issuer, String subject, String workspace, String key, int revision) {
        return read(issuer, subject, workspace, scope -> {
            var found = store.revision(scope, key, revision);
            if (found != null && !referenceScope(issuer, subject, scope)) {
                throw new BusinessException(ProjectEvidenceErrorCode.EVIDENCE_SCOPE_UNAVAILABLE);
            }
            return found;
        });
    }

    /** 新项目尚未保存时仍须确认选定空间可用且属于权威参考空间。 */
    public Read<Boolean> referenceAccess(String issuer, String subject, String workspace) {
        return read(issuer, subject, workspace, scope -> referenceScope(issuer, subject, scope));
    }

    private boolean referenceScope(String issuer, String subject, ProjectReadStore.Scope scope) {
        return scope.equals(store.resolve(issuer.getBytes(StandardCharsets.UTF_8), subject.getBytes(StandardCharsets.UTF_8), "reference"));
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
    private record Checked<T>(Read<T> read, boolean current) {}
}
