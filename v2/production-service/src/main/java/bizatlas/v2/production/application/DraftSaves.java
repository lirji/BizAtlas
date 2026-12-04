package bizatlas.v2.production.application;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.ErrorCode;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.function.Function;
import java.util.function.BiFunction;

import bizatlas.draft.DraftContent;
import bizatlas.draft.DraftContentRules;
import bizatlas.v2.production.application.DraftReadStore.Base;
import bizatlas.v2.production.application.DraftReads.Detail;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 迁移工作稿保存事务，保留同内容重试、精确基准和工作修订冲突。 */
@Service
@ConditionalOnProperty(name = "bizatlas.production.draft-write-enabled", havingValue = "true")
public class DraftSaves {
    private static final Pattern KNOWLEDGE_ID = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+");
    private static final long MAX_EXACT_NUMBER = 0xffff_ffffL;
    private final DraftReadStore reads;
    private final DraftSaveStore writes;
    private final DraftReads queries;
    private final DraftBaseLookup bases;
    private final DraftAccess access;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;

    public DraftSaves(DraftReadStore reads, DraftSaveStore writes, DraftReads queries, DraftBaseLookup bases, DraftAccess access,
                       ObjectMapper json, PlatformTransactionManager manager) {
        this.reads = reads;
        this.writes = writes;
        this.queries = queries;
        this.bases = bases;
        this.access = access;
        this.json = json;
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.setTimeout(8);
    }

    /** 草稿变更不改变已发行内容，借用策略锁串行处理同版授权和基准状态。 */
    public Detail save(DraftCaller caller, String workspace, String id, Command command) {
        var content = DraftContentRules.checked(command.content());
        Base base = command.base();
        if (command.revision() < 0 || (base != null && (base.id() == null || base.id().length() > 191
                || !KNOWLEDGE_ID.matcher(base.id()).matches() || base.version() < 1 || base.version() > MAX_EXACT_NUMBER
                || base.release() < 1 || base.release() > MAX_EXACT_NUMBER))) {
            throw new Rejected(Reason.INVALID);
        }
        Base authority = base != null && base.authorityEdition() ? base : null;
        if (authority != null) requireAuthorityBase(caller, workspace, authority, content.type());
        var result = withWriter(caller, workspace, scope -> persist(scope, id, command.revision(), content, base, authority));
        // 两个服务的事务独立。若保存时权威基准失效，工作行保留给恢复处理，不披露提交结果。
        if (authority != null) requireReadable(queries.detail(caller, workspace, id));
        return result;
    }

    /** 导入及模型候选都没有发行基准。外层已复核作者资格，草稿和业务回执随同一事务提交。 */
    Detail saveUnbased(DraftReadStore.Scope scope, String id, DraftContent content) {
        return persist(scope, id, 0, DraftContentRules.checked(content), null, null);
    }

    private Detail persist(DraftReadStore.Scope scope, String id, long revision, DraftContent content, Base base, Base authority) {
        String payload = json.writeValueAsString(content);
        if (authority != null && !DraftBaseLookup.REFERENCE_WORKSPACE.equals(scope.workspaceKey())) {
            throw new Rejected(Reason.MISSING);
        }
        var current = reads.draft(scope, id);
        // 网络中断后作者可能重发已提交内容。同一基准和规范正文可回读当前修订，避免制造新修订。
        if (current != null && Objects.equals(base, current.base())
                && json.readTree(current.payload()).equals(json.readTree(payload))) {
            return new Detail(current, reads.images(scope, id));
        }
        String catalog = reads.classificationCatalog(scope);
        if (catalog == null || !json.readTree(catalog).path("topics").path(content.topic()).path("domains").has(content.domain())) {
            throw new Rejected(Reason.CLASSIFICATION);
        }
        if (current == null) {
            if (revision != 0 || writes.exists(scope, id)) {
                throw new Rejected(Reason.MISSING);
            }
            // 基准保留具体发行和知识版本，保证草稿后续送审和历史核对能够回到同一引用。
            Long origin = base == null || authority != null ? null : writes.visibleBase(scope, base, content.type());
            if (base != null && authority == null && origin == null) {
                throw new Rejected(Reason.MISSING);
            }
            requireOne(writes.create(scope, id, origin, origin == null ? null : base.release(), authority, payload));
        } else if (!Objects.equals(base, current.base())
                || !content.type().equals(json.readTree(current.payload()).path("type").asText())
                || writes.advance(scope, id, revision, payload) != 1) {
            throw new Rejected(Reason.CONFLICT);
        }
        var saved = reads.draft(scope, id);
        if (saved == null) {
            throw new Rejected(Reason.UNAVAILABLE);
        }
        requireOne(writes.audit(scope, id, id + "@" + saved.revision()));
        return new Detail(saved, reads.images(scope, id));
    }

    private void requireAuthorityBase(DraftCaller caller, String workspace, Base base, String type) {
        if (!requireReadable(queries.referenceEditor(caller, workspace))) throw new Rejected(Reason.MISSING);
        var checked = bases.verify(caller, Set.of(base));
        switch (checked.decision()) {
            case FORBIDDEN -> throw new Rejected(Reason.FORBIDDEN);
            case UNAVAILABLE -> throw new Rejected(Reason.UNAVAILABLE);
            case CHECKED -> {
                if (!type.equals(checked.allowed().get(base))) throw new Rejected(Reason.MISSING);
            }
        }
    }

    /** 图片和正文共用策略锁，保证失权与工作稿变更按同一顺序处理。 */
    <T> T withWriter(DraftCaller caller, String workspace, Function<DraftReadStore.Scope, T> command) {
        return withWriter(caller, workspace, DraftAccess.Use.DRAFT, false, (scope, permission) -> command.apply(scope));
    }

    /** 负责人可操作自己的任务。涉及正文的用例另行使用稿件写入围栏。 */
    <T> T withTaskWriter(DraftCaller caller, String workspace, Function<ContentTaskStore.TaskScope, T> command) {
        return withWriter(caller, workspace, DraftAccess.Use.CONTENT_TASK, false,
                (scope, permission) -> command.apply(new ContentTaskStore.TaskScope(scope, permission.domains())));
    }

    /** 生成草稿同时涉及正文及分域任务。沿两种用途确认权限，仍按任务回执的领域访问任务。 */
    <T> T withDraftTaskWriter(DraftCaller caller, String workspace, Function<ContentTaskStore.TaskScope, T> command) {
        return withWriter(caller, workspace, DraftAccess.Use.CONTENT_TASK, true,
                (scope, permission) -> command.apply(new ContentTaskStore.TaskScope(scope, permission.domains())));
    }

    private <T> T withWriter(DraftCaller caller, String workspace, DraftAccess.Use use, boolean alsoDraft,
                             BiFunction<DraftReadStore.Scope, DraftAccess.Permission, T> command) {
        byte[] issuingBytes = caller.issuer() == null ? new byte[0] : caller.issuer().getBytes(StandardCharsets.UTF_8);
        byte[] subjectBytes = caller.subject() == null ? new byte[0] : caller.subject().getBytes(StandardCharsets.UTF_8);
        if (issuingBytes.length < 1 || issuingBytes.length > 512 || subjectBytes.length < 1 || subjectBytes.length > 255) {
            throw new Rejected(Reason.FORBIDDEN);
        }
        var resolved = reads.resolve(issuingBytes, subjectBytes, workspace, access.live());
        // Authority 的网络复核放在事务前，防止外部等待持有本地策略和导入事务的锁。
        if (alsoDraft) requirePermission(access.check(caller, resolved, DraftAccess.Use.DRAFT));
        var permission = requirePermission(access.check(caller, resolved, use));
        return Objects.requireNonNull(transaction.execute(status -> {
            writes.lockEpoch();
            var scope = reads.resolve(issuingBytes, subjectBytes, workspace, access.live());
            if (!resolved.equals(scope)) {
                throw new Rejected(Reason.FORBIDDEN);
            }
            return command.apply(scope, permission);
        }));
    }

    private static DraftAccess.Permission requirePermission(DraftAccess.Permission permission) {
        return switch (permission.decision()) {
            case FORBIDDEN -> throw new Rejected(Reason.FORBIDDEN);
            case UNAVAILABLE -> throw new Rejected(Reason.UNAVAILABLE);
            case ALLOWED -> permission;
        };
    }

    static <T> T requireReadable(DraftReads.Read<T> read) {
        return switch (read.decision()) {
            case FOUND -> read.value();
            case FORBIDDEN -> throw new Rejected(Reason.FORBIDDEN);
            case MISSING -> throw new Rejected(Reason.MISSING);
            case UNAVAILABLE -> throw new Rejected(Reason.UNAVAILABLE);
        };
    }

    static void requireOne(int rows) {
        if (rows != 1) {
            throw new Rejected(Reason.UNAVAILABLE);
        }
    }

    public record Command(long revision, Base base, DraftContent content) {}
    /** 实际写用例的错误原因与已发布的响应编码共用一个定义。 */
    public enum Reason implements ErrorCode {
        INVALID("DRAFT_INVALID", "草稿标识或请求无效", FailureCategory.VALIDATION),
        CLASSIFICATION("DRAFT_CLASSIFICATION_INVALID", "草稿分类无效", FailureCategory.VALIDATION),
        FORBIDDEN("DRAFT_FORBIDDEN", "当前身份不能编辑草稿", FailureCategory.AUTHORIZATION),
        MISSING("DRAFT_NOT_FOUND", "草稿不存在", FailureCategory.NOT_FOUND),
        CONFLICT("DRAFT_REVISION_CONFLICT", "草稿修订冲突", FailureCategory.CONFLICT),
        UNAVAILABLE("DRAFT_UNAVAILABLE", "工作草稿依赖不可用", FailureCategory.DEPENDENCY),
        CONTENT_INVALID("DRAFT_CONTENT_INVALID", "草稿正文校验失败", FailureCategory.VALIDATION),
        IMAGE_INVALID("DRAFT_IMAGE_INVALID", "PNG 内容或使用许可无效", FailureCategory.VALIDATION),
        IMAGE_COUNT("DRAFT_IMAGE_COUNT", "工作草稿图片数量超出上限", FailureCategory.VALIDATION);

        private final String code;
        private final String message;
        private final FailureCategory category;

        Reason(String code, String message, FailureCategory category) {
            this.code = code;
            this.message = message;
            this.category = category;
        }

        @Override public String code() { return code; }
        @Override public String message() { return message; }
        @Override public FailureCategory category() { return category; }
    }

    /** 稳定业务原因由 HTTP 适配器映射，事务对拒绝与失败统一回滚。 */
    public static final class Rejected extends BusinessException {
        private final Reason reason;

        Rejected(Reason reason) {
            this(reason, null);
        }

        Rejected(Reason reason, Throwable cause) {
            super(reason, reason.message(), cause);
            this.reason = reason;
        }

        /** 调用方转换为相应契约状态。 */
        public Reason reason() {
            return reason;
        }
    }
}
