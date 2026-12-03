package bizatlas.v2.production.application;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 生产工作稿只在作者和当前管理员权限均相符时披露。 */
@Service
public class DraftReads {
    private final DraftReadStore store;
    private final TransactionTemplate transaction;

    public DraftReads(DraftReadStore store, PlatformTransactionManager manager) {
        this.store = store;
        transaction = new TransactionTemplate(manager);
        transaction.setReadOnly(true);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setTimeout(6);
    }

    /** 分类与工作稿沿用相同的空间授权及当前策略检查。 */
    public Read<String> catalog(String issuer, String subject, String workspace) {
        return read(issuer, subject, workspace, store::classificationCatalog);
    }

    /** 保持列表轻量，图片元数据由详情读取。 */
    public Read<Listing> list(String issuer, String subject, String workspace) {
        return read(issuer, subject, workspace, scope -> new Listing(scope.workspaceKey(),
                store.drafts(scope).stream().map(draft -> new Detail(draft, List.of())).toList()));
    }

    /** 同一快照确认草稿基准、作者归属和图片元数据。 */
    public Read<Detail> detail(String issuer, String subject, String workspace, String id) {
        return read(issuer, subject, workspace, scope -> {
            var draft = store.draft(scope, id);
            return draft == null ? null : new Detail(draft, store.images(scope, id));
        });
    }

    /** 在同一披露事务内核对基准仍有效，再取草稿原图。 */
    public Read<DraftReadStore.Binary> image(String issuer, String subject, String workspace, String id, String asset) {
        return read(issuer, subject, workspace, scope -> store.draft(scope, id) == null ? null : store.image(scope, id, asset));
    }

    private <T> Read<T> read(String issuer, String subject, String workspace, Function<DraftReadStore.Scope, T> query) {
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
                boolean allowed = scope != null && scope.administrator();
                T value = allowed ? query.apply(scope) : null;
                Decision decision = allowed ? (value == null ? Decision.MISSING : Decision.FOUND) : Decision.FORBIDDEN;
                // 最后读取当前策略修订。若并发失权已生效，丢弃刚装配的草稿和图片结果并重新判定。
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
    public record Detail(DraftReadStore.Draft draft, List<DraftReadStore.Image> images) {}
    public record Listing(String workspace, List<Detail> drafts) {}
    private record Checked<T>(Read<T> read, boolean current) {}
}
