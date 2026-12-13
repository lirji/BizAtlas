package bizatlas.v2.authority.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.LongFunction;
import java.util.function.Supplier;

import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.ExactPath;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.ReferenceIllustration;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 复用 V1 的策略修订不变量，先读业务快照，最后用同库共享锁确认修订。 */
@Service
public class VerifyMembership {
    private final MembershipRepository repository;
    private final TransactionTemplate transaction;

    public VerifyMembership(MembershipRepository repository, PlatformTransactionManager manager) {
        this.repository = repository;
        transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setReadOnly(true);
        transaction.setTimeout(6);
    }

    /** 单次并发变更时重试。持续变化时交付受控不可用，不泄漏未验证状态。 */
    public Decision verify(IdentitySubject subject, ExactKnowledge reference) {
        return protect(subject, () -> repository.isMember(reference) ? reference : null).decision();
    }

    /** 图谱路径的全部端点和关系必须来自同一策略修订和权威快照。 */
    public Decision verifyPath(IdentitySubject subject, ExactPath path) {
        return protect(subject, () -> {
            if (!path.nodes().stream().allMatch(repository::isMember)) {
                return null;
            }
            for (int hop = 0; hop < path.relations().size(); hop++) {
                if (!repository.isEdge(path.relations().get(hop), path.nodes().get(hop), path.nodes().get(hop + 1))) {
                    return null;
                }
            }
            return path;
        }).decision();
    }

    /** 每条关系的当前业务依据和有效条件，与端点权限一起在权威快照读取。 */
    public Read<List<MembershipRepository.GraphDetail>> describePath(IdentitySubject subject, ExactPath path) {
        return protect(subject, () -> {
            if (!path.nodes().stream().allMatch(repository::isMember)) {
                return null;
            }
            var edges = new ArrayList<MembershipRepository.GraphDetail>(path.relations().size());
            for (int hop = 0; hop < path.relations().size(); hop++) {
                var edge = repository.describeEdge(path.relations().get(hop), path.nodes().get(hop), path.nodes().get(hop + 1));
                if (edge == null) {
                    return null;
                }
                edges.add(edge);
            }
            return List.copyOf(edges);
        });
    }

    /** 发行拓扑仅用于候选召回，日期和证据在披露前重新取证。 */
    public Read<List<MembershipRepository.GraphEdge>> graphRows(IdentitySubject subject, long sequence, ExactKnowledge after, int limit) {
        return protect(subject, () -> repository.hasRelease(sequence) ? repository.graphRows(sequence, after, limit) : null);
    }

    /** 先查知识可读性，再以同一策略快照确认素材归属和用途。 */
    public Read<MembershipRepository.IllustrationBinding> verifyIllustration(IdentitySubject subject, ReferenceIllustration illustration) {
        return protect(subject, () -> repository.isMember(illustration.reference())
                ? repository.referenceIllustration(illustration) : null);
    }

    /** 公式数据与精确知识、权限和撤回使用同一权威快照。 */
    public Read<String> calculation(IdentitySubject subject, ExactKnowledge reference) {
        return protect(subject, () -> repository.isMember(reference) ? repository.calculationDefinition(reference) : null);
    }

    /** 只交付当前允许索引的派生文本及本次披露修订。 */
    public Read<MembershipRepository.SearchDocument> searchDocument(IdentitySubject subject, ExactKnowledge reference) {
        return protect(subject, () -> repository.searchDocument(reference));
    }

    /** 助手取得同一授权快照的全部证据，任一版本失效时不返回部分正文。 */
    public Read<List<AnswerEvidence>> answerEvidence(IdentitySubject subject, List<ExactKnowledge> references) {
        return protect(subject, () -> {
            if (references.isEmpty()) return List.of();
            // 批量查询不依赖数据库返回顺序。按完整引用回填，保留重复项并隔离历次发行。
            var documents = new HashMap<ExactKnowledge, MembershipRepository.AnswerDocument>();
            for (var document : repository.answerDocuments(references.stream().distinct().toList())) {
                documents.put(document.reference(), document);
            }
            var evidence = new ArrayList<AnswerEvidence>(references.size());
            for (var reference : references) {
                var document = documents.get(reference);
                if (document == null) {
                    return null;
                }
                evidence.add(AnswerEvidence.from(reference, document));
            }
            return List.copyOf(evidence);
        });
    }

    /** 全量派生每页按真实发行成员读取，缺少派生正文会在接入层阻止安装。 */
    public Read<List<MembershipRepository.SearchRow>> searchRows(IdentitySubject subject, long sequence, String after, int limit) {
        return protect(subject, () -> repository.hasRelease(sequence) ? repository.searchRows(sequence, after, limit) : null);
    }

    /** 确认失效事件所针对的精确知识版本和当前披露修订。 */
    public Read<ExactKnowledge> withdrawal(IdentitySubject subject, ExactKnowledge reference) {
        return protect(subject, () -> repository.isWithdrawn(reference) ? reference : null);
    }

    /** 搜索候选在同一个策略快照校验，失权时拒绝整批。 */
    public Read<List<ExactKnowledge>> verifyMembers(IdentitySubject subject, long sequence, List<ExactKnowledge> references) {
        return protect(subject, () -> {
            if (!repository.hasRelease(sequence)) {
                return null;
            }
            return references.isEmpty() ? List.of() : repository.members(sequence, references);
        });
    }

    /** 获取发布事务已经提交的探索指针并确认当前调用者仍可读。 */
    public Read<Long> head(IdentitySubject subject) {
        return protect(subject, repository::headSequence);
    }

    /** 当前账号经外部身份映射后才可作为会话所有人。 */
    public Read<MembershipRepository.HistoryOwner> historyOwner(IdentitySubject subject) {
        return protect(subject, () -> repository.historyOwner(subject));
    }

    /** 校验历史这一批引用及来源，保护旧回答的完整披露。 */
    public Read<Boolean> verifyHistory(IdentitySubject subject, List<ExactKnowledge> references) {
        return protect(subject, () -> references.stream().allMatch(repository::historySourcesAllowed));
    }

    /** 授权、成员及披露字段共享同一快照。最后检查当前修订，先前读取的结果随策略变化一并作废。 */
    <T> Read<T> protect(IdentitySubject subject, Supplier<T> load) {
        return protect(() -> repository.mayReadReference(subject), load);
    }

    /** 派生读取可以按本次授权事务的策略修订隔离复用，仍接受末尾策略锁复核。 */
    <T> Read<T> protect(IdentitySubject subject, LongFunction<T> load) {
        return protect(() -> repository.mayReadReference(subject), load);
    }

    /** 授权谓词必须使用当前权威事务，使不同空间同样受策略修订约束。 */
    <T> Read<T> protect(BooleanSupplier mayRead, Supplier<T> load) {
        return protect(mayRead, epoch -> load.get());
    }

    private <T> Read<T> protect(BooleanSupplier mayRead, LongFunction<T> load) {
        for (int attempt = 0; attempt < 2; attempt++) {
            var checked = Objects.requireNonNull(transaction.execute(status -> {
                long epoch = repository.snapshotEpoch();
                Decision decision = Decision.FORBIDDEN;
                T value = null;
                if (mayRead.getAsBoolean()) {
                    value = load.apply(epoch);
                    decision = value == null ? Decision.ABSENT : Decision.MEMBER;
                }
                return new Result<>(new Read<>(decision, value, epoch), epoch == repository.currentEpoch());
            }));
            if (checked.valid()) {
                return checked.read();
            }
        }
        return new Read<>(Decision.UNAVAILABLE, null, 0);
    }

    public enum Decision { MEMBER, ABSENT, FORBIDDEN, UNAVAILABLE }
    public record Read<T>(Decision decision, T value, long policyEpoch) {}
    public record AnswerEvidence(ExactKnowledge reference, String inputSha256, String title, String excerpt, boolean truncated,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) List<ExcerptRange> answerPointExclusions) {
        private static final int MAX_EXCERPT = 300;

        /** 原摘录及索引摘要保留历史口径，仅补充反例在原摘录内的半开码点区间。 */
        static AnswerEvidence from(ExactKnowledge reference, MembershipRepository.AnswerDocument document) {
            String text = document.indexedText();
            int end = text.offsetByCodePoints(0, Math.min(text.codePointCount(0, text.length()), MAX_EXCERPT));
            return new AnswerEvidence(reference, document.inputSha256(), document.title(), text.substring(0, end),
                    document.truncated() || end != text.length(), exclusions(document, end));
        }

        private static List<ExcerptRange> exclusions(MembershipRepository.AnswerDocument document, int excerptEnd) {
            if (!"RULE".equals(document.kind())) return List.of();
            String counterexample = document.counterexample();
            if (counterexample == null || counterexample.isBlank()) return null;
            String text = document.indexedText();
            counterexample = counterexample.strip();
            int index = text.indexOf(counterexample);
            // 搜索派生原文无法定位反例时，摘录仍可回读，答点不再猜测哪段是规则。
            if (index < 0) return null;
            var ranges = new ArrayList<ExcerptRange>();
            while (index >= 0 && index < excerptEnd) {
                int end = index + counterexample.length();
                ranges.add(new ExcerptRange(text.codePointCount(0, index), text.codePointCount(0, Math.min(end, excerptEnd))));
                index = text.indexOf(counterexample, end);
            }
            return List.copyOf(ranges);
        }
    }
    /** 半开区间按原摘录的 Unicode 码点计数。 */
    public record ExcerptRange(int startCodePoint, int endCodePoint) {}
    private record Result<T>(Read<T> read, boolean valid) {}
}
