package bizatlas.v2.production.application;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import bizatlas.v2.production.application.DraftReadStore.Base;
import bizatlas.v2.production.application.DraftReadStore.Draft;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 生产工作稿只在作者和当前管理员权限均相符时披露。 */
@Service
public class DraftReads {
    private final DraftReadStore store;
    private final DraftBaseLookup bases;
    private final DraftAccess access;
    private final TransactionTemplate transaction;

    public DraftReads(DraftReadStore store, DraftBaseLookup bases, DraftAccess access, PlatformTransactionManager manager) {
        this.store = store;
        this.bases = bases;
        this.access = access;
        transaction = new TransactionTemplate(manager);
        transaction.setReadOnly(true);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setTimeout(6);
    }

    /** 分类与工作稿沿用相同的空间授权及当前策略检查。 */
    public Read<String> catalog(DraftCaller caller, String workspace) {
        return read(caller, workspace, scope -> Prepared.plain(store.classificationCatalog(scope)));
    }

    /** 保持列表轻量，图片元数据由详情读取。 */
    public Read<Listing> list(DraftCaller caller, String workspace) {
        return read(caller, workspace, scope -> {
            var drafts = store.drafts(scope);
            var candidates = drafts.stream().filter(Draft::authorityBase).map(Draft::base).collect(Collectors.toUnmodifiableSet());
            return new Prepared<>(candidates, allowed -> new Listing(scope.workspaceKey(), drafts.stream()
                    .filter(draft -> visible(draft, allowed)).map(draft -> new Detail(draft, List.of())).toList()));
        });
    }

    /** 同一快照确认草稿基准、作者归属和图片元数据。 */
    public Read<Detail> detail(DraftCaller caller, String workspace, String id) {
        return read(caller, workspace, scope -> {
            var draft = store.draft(scope, id);
            return draft == null ? null : Prepared.draft(draft, new Detail(draft, store.images(scope, id)));
        });
    }

    /** 在同一披露事务内核对基准仍有效，再取草稿原图。 */
    public Read<DraftReadStore.Binary> image(DraftCaller caller, String workspace, String id, String asset) {
        return read(caller, workspace, scope -> {
            var draft = store.draft(scope, id);
            return draft == null ? null : Prepared.draft(draft, store.image(scope, id, asset));
        });
    }

    /** 权威查询先鉴别当前本地空间，避免向权威提交其他工作空间的起草请求。 */
    Read<Boolean> referenceEditor(DraftCaller caller, String workspace) {
        return read(caller, workspace, scope -> Prepared.plain(DraftBaseLookup.REFERENCE_WORKSPACE.equals(scope.workspaceKey())));
    }

    private <T> Read<T> read(DraftCaller caller, String workspace, Function<DraftReadStore.Scope, Prepared<T>> query) {
        if (caller.issuer() == null || caller.subject() == null || caller.issuer().isBlank() || caller.subject().isBlank()) {
            return new Read<>(Decision.FORBIDDEN, null);
        }
        byte[] issuingBytes = caller.issuer().getBytes(StandardCharsets.UTF_8);
        byte[] subjectBytes = caller.subject().getBytes(StandardCharsets.UTF_8);
        if (issuingBytes.length > 512 || subjectBytes.length > 255) {
            return new Read<>(Decision.FORBIDDEN, null);
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            var local = Objects.requireNonNull(transaction.execute(status -> {
                long epoch = store.snapshotEpoch();
                var scope = store.resolve(issuingBytes, subjectBytes, workspace, access.live());
                boolean allowed = scope != null && (access.live() || scope.administrator());
                Prepared<T> value = allowed ? query.apply(scope) : null;
                boolean reference = allowed && DraftBaseLookup.REFERENCE_WORKSPACE.equals(scope.workspaceKey());
                return new Snapshot<>(value, allowed ? scope : null, reference, epoch, epoch == store.currentEpoch());
            }));
            if (!local.current()) continue;
            var permission = access.check(caller, local.scope(), DraftAccess.Use.DRAFT).decision();
            if (permission == DraftAccess.Decision.FORBIDDEN) return new Read<>(Decision.FORBIDDEN, null);
            if (permission == DraftAccess.Decision.UNAVAILABLE) return new Read<>(Decision.UNAVAILABLE, null);
            if (local.value() == null) return new Read<>(Decision.MISSING, null);
            var candidates = local.reference() ? local.value().candidates() : Set.<Base>of();
            var remote = bases.verify(caller, candidates);
            if (remote.decision() == DraftBaseLookup.Decision.FORBIDDEN) return new Read<>(Decision.FORBIDDEN, null);
            if (remote.decision() == DraftBaseLookup.Decision.UNAVAILABLE) return new Read<>(Decision.UNAVAILABLE, null);
            // 权威调用期间不持有本地数据库锁。返回前重查本地修订，失权时丢弃已装配的内容。
            if (local.epoch() == Objects.requireNonNull(transaction.execute(status -> store.currentEpoch()))) {
                return visibleResult(local.value().select().apply(remote.allowed()));
            }
        }
        return new Read<>(Decision.UNAVAILABLE, null);
    }

    private static boolean visible(Draft draft, Map<Base, String> allowed) {
        return !draft.authorityBase() || draft.type() != null && draft.type().equals(allowed.get(draft.base()));
    }

    private static <T> Read<T> visibleResult(T value) {
        return new Read<>(value == null ? Decision.MISSING : Decision.FOUND, value);
    }

    public enum Decision { FOUND, MISSING, FORBIDDEN, UNAVAILABLE }
    public record Read<T>(Decision decision, T value) {}
    public record Detail(DraftReadStore.Draft draft, List<DraftReadStore.Image> images) {}
    public record Listing(String workspace, List<Detail> drafts) {}
    private record Snapshot<T>(Prepared<T> value, DraftReadStore.Scope scope, boolean reference, long epoch, boolean current) {}

    private record Prepared<T>(Set<Base> candidates, Function<Map<Base, String>, T> select) {
        static <T> Prepared<T> plain(T value) {
            return new Prepared<>(Set.of(), allowed -> value);
        }

        static <T> Prepared<T> draft(Draft draft, T value) {
            if (value == null) return null;
            return draft.authorityBase() ? new Prepared<>(Set.of(draft.base()), allowed -> visible(draft, allowed) ? value : null)
                    : plain(value);
        }
    }
}
