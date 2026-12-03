package bizatlas.v2.production.application;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.ErrorCode;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.function.Function;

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
    private final DraftReadStore reads;
    private final DraftSaveStore writes;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;

    public DraftSaves(DraftReadStore reads, DraftSaveStore writes, ObjectMapper json, PlatformTransactionManager manager) {
        this.reads = reads;
        this.writes = writes;
        this.json = json;
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.setTimeout(8);
    }

    /** 草稿变更不改变已发行内容，借用策略锁串行处理同版授权和基准状态。 */
    public Detail save(String issuer, String subject, String workspace, String id, Command command) {
        var content = DraftContentRules.checked(command.content());
        Base base = command.base();
        if (command.revision() < 0 || (base != null && (base.id() == null || base.id().length() > 191
                || !KNOWLEDGE_ID.matcher(base.id()).matches() || base.version() < 1 || base.release() < 1))) {
            throw new Rejected(Reason.INVALID);
        }
        String payload = json.writeValueAsString(content);
        return withWriter(issuer, subject, workspace, scope -> {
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
                if (command.revision() != 0 || writes.exists(scope, id)) {
                    throw new Rejected(Reason.MISSING);
                }
                // 基准保留具体发行和知识版本，保证草稿后续送审和历史核对能够回到同一引用。
                Long origin = base == null ? null : writes.visibleBase(scope, base, content.type());
                if (base != null && origin == null) {
                    throw new Rejected(Reason.MISSING);
                }
                requireOne(writes.create(scope, id, origin, base == null ? null : base.release(), payload));
            } else if (!Objects.equals(base, current.base())
                    || !content.type().equals(json.readTree(current.payload()).path("type").asText())
                    || writes.advance(scope, id, command.revision(), payload) != 1) {
                throw new Rejected(Reason.CONFLICT);
            }
            var saved = reads.draft(scope, id);
            if (saved == null) {
                throw new Rejected(Reason.UNAVAILABLE);
            }
            requireOne(writes.audit(scope, id, id + "@" + saved.revision()));
            return new Detail(saved, reads.images(scope, id));
        });
    }

    /** 图片和正文共用策略锁，保证失权与工作稿变更按同一顺序处理。 */
    <T> T withWriter(String issuer, String subject, String workspace, Function<DraftReadStore.Scope, T> command) {
        byte[] issuingBytes = issuer == null ? new byte[0] : issuer.getBytes(StandardCharsets.UTF_8);
        byte[] subjectBytes = subject == null ? new byte[0] : subject.getBytes(StandardCharsets.UTF_8);
        if (issuingBytes.length < 1 || issuingBytes.length > 512 || subjectBytes.length < 1 || subjectBytes.length > 255) {
            throw new Rejected(Reason.FORBIDDEN);
        }
        return Objects.requireNonNull(transaction.execute(status -> {
            writes.lockEpoch();
            var scope = reads.resolve(issuingBytes, subjectBytes, workspace);
            if (scope == null || !scope.administrator()) {
                throw new Rejected(Reason.FORBIDDEN);
            }
            return command.apply(scope);
        }));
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
