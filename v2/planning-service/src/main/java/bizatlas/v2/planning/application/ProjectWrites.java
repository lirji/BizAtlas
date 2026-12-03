package bizatlas.v2.planning.application;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.ErrorCode;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;

import bizatlas.projectcontext.ProjectContext;
import bizatlas.projectcontext.ProjectContextRules;
import bizatlas.v2.planning.application.ProjectReadStore.Revision;
import bizatlas.v2.planning.application.ProjectReadStore.Scope;
import bizatlas.v2.planning.application.ProjectWriteStore.Head;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 在独立规划副本内维持固定发行、幂等命令和完整的历史修订。 */
@Service
@ConditionalOnProperty(name = "bizatlas.planning.write-enabled", havingValue = "true")
public class ProjectWrites {
    private static final long MAX_RELEASE = 4_294_967_295L;
    private final ProjectReadStore reads;
    private final ProjectWriteStore writes;
    private final ProjectKnowledgeEvidence knowledge;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;

    public ProjectWrites(ProjectReadStore reads, ProjectWriteStore writes, ProjectKnowledgeEvidence knowledge, ObjectMapper json,
                         PlatformTransactionManager manager) {
        this.reads = reads;
        this.writes = writes;
        this.knowledge = knowledge;
        this.json = json;
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.setTimeout(8);
    }

    /** 创建请求键也作为稳定项目键，重放返回原始历史快照。 */
    public Revision create(String issuer, String subject, String bearer, String workspace, String key, Create input) {
        if (input.release() < 1 || input.release() > MAX_RELEASE) {
            throw new Rejected(Reason.INVALID);
        }
        String title = ProjectContextRules.title(input.title());
        ProjectContext context = ProjectContextRules.checked(input.context());
        return write(issuer, subject, bearer, workspace, context, scope -> input.release(), (scope, release) -> {
            Head existing = writes.project(scope, key);
            if (existing != null) {
                if (!existing.title().equals(title) || existing.release() != input.release()
                        || !same(writes.replay(existing.id(), key), 1, context)) {
                    throw new Rejected(Reason.CONFLICT);
                }
                return receipt(scope, key, 1);
            }
            verifySystems(scope, input.release(), context);
            requireOne(writes.create(scope, key, title, input.release()));
            Head head = writes.project(scope, key);
            if (head == null) {
                throw new Rejected(Reason.UNAVAILABLE);
            }
            requireOne(writes.append(head.id(), 1, key, json.writeValueAsString(context)));
            return receipt(scope, key, 1);
        });
    }

    /** 按期望修订原子追加快照，保留旧请求键和相同请求的原始回执。 */
    public Revision revise(String issuer, String subject, String bearer, String workspace, String key, int expected,
                           String request, ProjectContext input) {
        if (expected < 1 || expected == Integer.MAX_VALUE) {
            throw new Rejected(Reason.INVALID);
        }
        ProjectContext context = ProjectContextRules.checked(input);
        return write(issuer, subject, bearer, workspace, context, scope -> {
            var project = writes.project(scope, key);
            return project == null ? null : project.release();
        }, (scope, release) -> {
            Head head = writes.project(scope, key);
            if (release == null || head == null) {
                throw new Rejected(Reason.MISSING);
            }
            if (head.release() != release) throw new Rejected(Reason.CONFLICT);
            int revision = expected + 1;
            var replay = writes.replay(head.id(), request);
            if (replay != null) {
                if (!same(replay, revision, context)) {
                    throw new Rejected(Reason.CONFLICT);
                }
                return receipt(scope, key, revision);
            }
            if (head.revision() != expected) {
                throw new Rejected(Reason.CONFLICT);
            }
            verifySystems(scope, head.release(), context);
            if (writes.advance(scope, head.id(), expected) != 1) {
                throw new Rejected(Reason.CONFLICT);
            }
            requireOne(writes.append(head.id(), revision, request, json.writeValueAsString(context)));
            return receipt(scope, key, revision);
        });
    }

    private Revision write(String issuer, String subject, String bearer, String workspace, ProjectContext context,
                           Function<Scope, Long> releaseFor, BiFunction<Scope, Long, Revision> work) {
        byte[] issuingBytes = issuer == null ? new byte[0] : issuer.getBytes(StandardCharsets.UTF_8);
        byte[] subjectBytes = subject == null ? new byte[0] : subject.getBytes(StandardCharsets.UTF_8);
        if (issuingBytes.length < 1 || issuingBytes.length > 512 || subjectBytes.length < 1 || subjectBytes.length > 255) {
            throw new Rejected(Reason.FORBIDDEN);
        }
        var authorized = reads.resolve(issuingBytes, subjectBytes, workspace);
        if (authorized == null) throw new Rejected(Reason.FORBIDDEN);
        Long release = releaseFor.apply(authorized);
        // 跨服务检查放在事务外，避免依赖超时时长期持有规划库的公共策略锁。
        var systems = release == null ? List.<ProjectKnowledgeEvidence.Selection>of() : context.systems().stream()
                .map(choice -> new ProjectKnowledgeEvidence.Selection(choice.topic(), choice.module())).toList();
        requireCurrentLane(authorized, bearer, release, systems);
        return Objects.requireNonNull(transaction.execute(status -> {
            writes.lockEpoch();
            Scope scope = reads.resolve(issuingBytes, subjectBytes, workspace);
            if (!authorized.equals(scope)) {
                throw new Rejected(Reason.FORBIDDEN);
            }
            return work.apply(scope, release);
        }));
    }

    /** 旧投影即使尚有授权也不能写入，同一工作空间的绑定必须与权威账号一致。 */
    private void requireCurrentLane(Scope scope, String bearer, Long release, List<ProjectKnowledgeEvidence.Selection> systems) {
        ProjectKnowledgeEvidence.Lane confirmed;
        try {
            confirmed = knowledge.writeLane(bearer, scope.workspaceKey(), release, systems);
        } catch (BusinessException failure) {
            if (failure.error() instanceof Reason reason) throw new Rejected(reason, failure);
            throw failure;
        } catch (RestClientException failure) {
            throw new Rejected(Reason.UNAVAILABLE, failure);
        }
        if (confirmed == null || !scope.workspaceKey().equals(confirmed.workspace())
                || !ProjectKnowledgeEvidence.EXPLORE_CHANNEL.equals(confirmed.channel()) || !Objects.equals(release, confirmed.release())
                || confirmed.policyEpoch() < 1) {
            throw new Rejected(Reason.UNAVAILABLE);
        }
        if (!scope.accountLogin().equals(confirmed.account())) throw new Rejected(Reason.FORBIDDEN);
    }

    /** 在项目固定发行核对每条已选择系统所依赖的精确知识，防止新发行或撤权改变历史选型的依据。 */
    private void verifySystems(Scope scope, long sequence, ProjectContext context) {
        var release = writes.release(scope, sequence);
        if (release == null) {
            throw new Rejected(Reason.MISSING);
        }
        if (context.systems().isEmpty()) {
            return;
        }
        if (release.catalog() == null) {
            throw new Rejected(Reason.SYSTEM_UNAVAILABLE);
        }
        var catalog = json.readTree(release.catalog());
        List<List<String>> byModule = context.systems().stream().map(choice -> references(catalog, choice)).toList();
        if (byModule.stream().anyMatch(List::isEmpty)) {
            throw new Rejected(Reason.SYSTEM_UNAVAILABLE);
        }
        var candidates = new HashSet<String>();
        byModule.forEach(candidates::addAll);
        var visible = new HashSet<>(writes.readableReferences(scope, release.id(), candidates));
        if (byModule.stream().anyMatch(refs -> refs.stream().noneMatch(visible::contains))) {
            throw new Rejected(Reason.SYSTEM_UNAVAILABLE);
        }
    }

    private static List<String> references(JsonNode catalog, ProjectContext.Choice choice) {
        for (var group : catalog.path("topics").path(choice.topic()).path("moduleGroups")) {
            for (var module : group.path("modules")) {
                if (choice.module().equals(module.path("key").asText())) {
                    var refs = new ArrayList<String>();
                    module.path("refs").forEach(ref -> refs.add(ref.asText()));
                    return refs;
                }
            }
        }
        return List.of();
    }

    private boolean same(ProjectWriteStore.Saved saved, int revision, ProjectContext context) {
        return saved != null && saved.revision() == revision && context.equals(json.readValue(saved.context(), ProjectContext.class));
    }

    private Revision receipt(Scope scope, String key, int revision) {
        Revision result = reads.revision(scope, key, revision);
        if (result == null) {
            throw new Rejected(Reason.UNAVAILABLE);
        }
        return result;
    }

    private static void requireOne(int rows) {
        if (rows != 1) {
            throw new Rejected(Reason.UNAVAILABLE);
        }
    }

    public record Create(String title, long release, ProjectContext context) {}
    /** 实际写用例的错误原因与已发布的响应编码共用一个定义。 */
    public enum Reason implements ErrorCode {
        INVALID("PROJECT_INVALID", "规划请求无效", FailureCategory.VALIDATION),
        FORBIDDEN("PROJECT_FORBIDDEN", "当前身份不能维护该项目", FailureCategory.AUTHORIZATION),
        MISSING("PROJECT_NOT_FOUND", "项目不存在", FailureCategory.NOT_FOUND),
        CONFLICT("PROJECT_REVISION_CONFLICT", "项目修订冲突", FailureCategory.CONFLICT),
        SYSTEM_UNAVAILABLE("PROJECT_SYSTEM_UNAVAILABLE", "当前发行无法选用该业务系统", FailureCategory.VALIDATION),
        UNAVAILABLE("PROJECT_UNAVAILABLE", "系统规划依赖不可用", FailureCategory.DEPENDENCY),
        CONTENT_INVALID("PROJECT_CONTEXT_INVALID", "系统规划语境无效", FailureCategory.VALIDATION);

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

    /** 执行失败通过事务回滚并保留可区分的接口结果。 */
    public static final class Rejected extends BusinessException {
        private final Reason reason;

        Rejected(Reason reason) {
            super(reason);
            this.reason = reason;
        }

        Rejected(Reason reason, Throwable cause) {
            super(reason, reason.message(), cause);
            this.reason = reason;
        }

        /** 调用方转换为稳定错误码。 */
        public Reason reason() {
            return reason;
        }
    }
}
