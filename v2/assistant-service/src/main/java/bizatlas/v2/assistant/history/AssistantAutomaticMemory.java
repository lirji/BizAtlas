package bizatlas.v2.assistant.history;

import java.io.IOException;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import bizatlas.v2.assistant.history.AssistantAutomaticMemorySql.CandidateRow;
import bizatlas.v2.assistant.history.AssistantAutomaticMemorySql.Policy;
import bizatlas.v2.assistant.history.AssistantHistoryReads.OwnerProof;
import bizatlas.v2.assistant.history.AssistantHistoryReads.Rejected;
import bizatlas.v2.assistant.history.AssistantHistorySql.Owner;
import bizatlas.v2.assistant.history.AssistantPersonalMemory.Change;
import bizatlas.v2.assistant.history.AssistantPersonalMemory.MemoryCategory;
import bizatlas.v2.assistant.history.AssistantPersonalMemory.Reference;
import bizatlas.v2.assistant.history.AssistantPersonalMemory.Source;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 候选确认与记忆修改在同一本机所有人范围完成。候选只源自授权后实际提交的回合。 */
final class AssistantAutomaticMemory {
    private static final int MAX_PENDING = 32;
    private static final int MAX_RECALL_ROWS = 50;
    private static final int MAX_RECALL_TERMS = 24;
    private static final int CANDIDATE_DAYS = 30;
    static final int MAX_VALID_DAYS = 365;
    private static final Policy DEFAULT = new Policy(false, 0);
    private final boolean available;
    private final AssistantAutomaticMemorySql store;
    private final AssistantPersonalMemorySql rows;
    private final AssistantPersonalMemory personal;
    private final AssistantHistoryReads authority;
    private final TransactionTemplate transaction;

    AssistantAutomaticMemory(boolean available, AssistantAutomaticMemorySql store, AssistantPersonalMemorySql rows,
                             AssistantPersonalMemory personal, AssistantHistoryReads authority, PlatformTransactionManager manager) {
        this.available = available;
        this.store = store;
        this.rows = rows;
        this.personal = personal;
        this.authority = authority;
        this.transaction = new TransactionTemplate(manager);
        transaction.setTimeout(5);
    }

    /** 缺省关闭。读取本人开关时不创建任何存储记录。 */
    Settings settings(String token) throws IOException, InterruptedException {
        var owner = authority.owner(token);
        var policy = settings(owner.owner());
        personal.confirmOwner(token, owner);
        return asSettings(policy);
    }

    /** 关闭时擦除待审正文，并使依赖原自动记忆设置的回执不能再次披露。 */
    Settings change(String token, boolean enabled, long expected) throws IOException, InterruptedException {
        requireAvailable();
        var owner = authority.owner(token);
        var settings = transaction.execute(status -> {
            var policy = lock(owner.owner());
            if (policy.enabled() == enabled && (policy.revision() == expected || policy.revision() == expected + 1)) {
                return policy;
            }
            if (policy.revision() != expected) throw new Rejected(409);
            AssistantPersonalMemory.checkWrite(store.changeSettings(owner.owner(), expected, enabled));
            if (!enabled) store.suppressCandidates(owner.owner(), null);
            return new Policy(enabled, expected + 1);
        });
        personal.confirmOwner(token, owner);
        return asSettings(Objects.requireNonNull(settings));
    }

    List<Candidate> pending(String token) throws IOException, InterruptedException {
        if (!available) return List.of();
        var owner = authority.owner(token);
        var policy = settings(owner.owner());
        var initial = policy.enabled() ? store.pending(owner.owner(), MAX_PENDING) : List.<CandidateRow>of();
        personal.confirmOwner(token, owner);
        if (!policy.equals(settings(owner.owner()))) throw new Rejected(409);
        if (initial.isEmpty()) return List.of();
        var current = store.pending(owner.owner(), MAX_PENDING).stream().map(Candidate::from).toList();
        if (!initial.stream().map(Candidate::from).toList().equals(current)) throw new Rejected(409);
        return current;
    }

    /** 确认、纠正和拒绝共用当前所有人锁。替代已有决策时必须提交所见精确修订。 */
    ReviewReceipt review(String token, String id, Review review) throws IOException, InterruptedException {
        requireAvailable();
        var owner = authority.owner(token);
        var receipt = transaction.execute(status -> decide(owner.owner(), id, review));
        personal.confirmOwner(token, owner);
        if (receipt == null) throw new Rejected(409);
        if (receipt.reference() != null && !personal.allCurrent(owner.owner(), List.of(receipt.reference()))) throw new Rejected(409);
        return receipt;
    }

    /** 当有当前本人确认内容可匹配时，最多选入一条，词法分数相同沿最近修订次序。 */
    Match match(OwnerProof expected, Jwt caller, String question) throws IOException, InterruptedException {
        if (!available || !AssistantPersonalMemory.canRead(caller)) return null;
        var terms = AssistantMemoryLanguage.recallTerms(question);
        if (terms.isEmpty()) return null;
        var policy = settings(expected.owner());
        if (!policy.enabled()) return null;
        var lookup = terms.stream().limit(MAX_RECALL_TERMS).toList();
        var best = rows.matching(expected.owner(), lookup, MAX_RECALL_ROWS).stream()
                .map(row -> new Scored(row, score(row, terms))).filter(item -> item.score() >= 2)
                .max(Comparator.comparingInt(Scored::score)).orElse(null);
        if (best == null) return null;
        var entry = AssistantPersonalMemory.Entry.from(best.row());
        personal.confirmOwner(caller.getTokenValue(), expected);
        if (!policy.equals(settings(expected.owner())) || !personal.allCurrent(expected.owner(), List.of(entry.reference()))) {
            throw new Rejected(409);
        }
        return new Match(entry, policy.revision());
    }

    private static int score(AssistantPersonalMemorySql.Row row, java.util.Set<String> terms) {
        return (int) AssistantMemoryLanguage.terms(row.text()).stream().filter(terms::contains).count();
    }

    /** 回合事务中先锁设置再锁确认条目，开关关闭或条目撤回都阻止并发保存。 */
    void requireCurrent(Owner owner, long revision) {
        var policy = store.lockSettings(owner);
        if (!available || policy == null || !policy.enabled() || policy.revision() != revision) throw new Rejected(409);
    }

    /**
     * 只和实际写入同一事务提交，失败重试由原回合键管理。终态摘要涵盖重复标点、空格及大小写差异。
     * 候选正文和主题始终保留在本人 MySQL，只有其确认修订可供本地取证。
     */
    void capture(Owner owner, String session, String turn, String question, long expected) {
        if (expected == 0) return;
        var draft = AssistantMemoryLanguage.extract(question);
        if (draft == null) return;
        var policy = store.lockSettings(owner);
        if (policy == null || !policy.enabled() || policy.revision() != expected) return;

        store.expireCandidates(owner);
        byte[] digest = AssistantMemoryLanguage.digest(owner, draft.category().code(), draft.body());
        if (store.forgotten(owner, digest) != 0 || duplicate(owner, draft.category(), draft.body()) != null
                || store.pendingCount(owner) >= MAX_PENDING) return;
        store.addCandidate(owner, UUID.randomUUID().toString(), session, turn, draft.category().code(), draft.body(),
                draft.topic(), digest, CANDIDATE_DAYS);
    }

    /** 与原会话清空使用相同事务，已独立确认的个人资料由个人记忆管理中心单独删除。 */
    void clearSession(Owner owner, String session) {
        if (store.lockSettings(owner) != null) store.suppressCandidates(owner, session);
    }

    private ReviewReceipt decide(Owner owner, String id, Review review) {
        var policy = lock(owner);
        if (!policy.enabled()) throw new Rejected(409);
        var row = store.candidate(owner, id);
        if (row == null) throw new Rejected(404);
        byte[] digest = review.digest();
        var state = CandidateState.read(row.state());
        if (state == CandidateState.ACCEPTED && row.decisionDigest() != null && MessageDigest.isEqual(digest, row.decisionDigest())) {
            return new ReviewReceipt(state.code, new Reference(row.confirmedId(), row.confirmedRevision()));
        }
        if (state == CandidateState.REJECTED && review.action() == ReviewAction.REJECT) return new ReviewReceipt(state.code, null);
        if (state != CandidateState.PENDING || !row.active()) throw new Rejected(409);

        if (review.action() == ReviewAction.REJECT) {
            AssistantPersonalMemory.checkWrite(store.settle(owner, id, CandidateState.REJECTED.code, null, null));
            return new ReviewReceipt(CandidateState.REJECTED.code, null);
        }
        var entry = confirm(owner, row, review);
        AssistantPersonalMemory.checkWrite(store.settle(owner, id, CandidateState.ACCEPTED.code, entry.reference(), digest));
        return new ReviewReceipt(CandidateState.ACCEPTED.code, entry.reference());
    }

    private AssistantPersonalMemory.Entry confirm(Owner owner, CandidateRow row, Review review) {
        if (!Objects.equals(review.replace(), reference(row.conflictId(), row.conflictRevision()))) throw new Rejected(409);
        var category = MemoryCategory.read(row.category());
        var existing = duplicate(owner, category, review.text());
        if (existing != null) {
            if (review.validDays() != null || review.replace() != null && !review.replace().equals(existing.reference())) throw new Rejected(409);
            return existing;
        }

        var change = new Change(category, review.text(), review.replace() == null ? 0 : review.replace().revision());
        var saved = review.replace() == null ? personal.create(owner, row.id(), change)
                : personal.revise(owner, review.replace().id(), change);
        AssistantPersonalMemory.checkWrite(store.markConfirmed(owner, saved.id(), saved.revision(), row.sourceSessionId(),
                row.sourceTurnId(), row.topicKey(), review.validDays()));
        return saved;
    }

    private AssistantPersonalMemory.Entry duplicate(Owner owner, MemoryCategory category, String text) {
        String normalized = AssistantMemoryLanguage.normalize(text);
        return rows.find(owner, "", MAX_RECALL_ROWS).stream()
                .filter(row -> category.code().equals(row.category()) && normalized.equals(AssistantMemoryLanguage.normalize(row.text())))
                .map(AssistantPersonalMemory.Entry::from).findFirst().orElse(null);
    }

    long declarationRevision(Owner owner, String question) {
        if (!available || !AssistantMemoryLanguage.privateDeclaration(question)) return 0;
        var policy = settings(owner);
        return policy.enabled() ? policy.revision() : 0;
    }

    long enabledRevision(Owner owner) {
        var policy = settings(owner);
        return policy.enabled() ? policy.revision() : 0;
    }

    private Policy settings(Owner owner) {
        if (!available) return DEFAULT;
        var policy = store.settings(owner);
        return policy == null ? DEFAULT : policy;
    }

    private Policy lock(Owner owner) {
        store.ensureSettings(owner);
        return Objects.requireNonNull(store.lockSettings(owner));
    }

    private Settings asSettings(Policy policy) {
        return new Settings(available, policy.enabled(), policy.revision());
    }

    private void requireAvailable() {
        if (!available) throw new Rejected(404);
    }

    private static Reference reference(String id, Long revision) {
        return id == null || revision == null ? null : new Reference(id, revision);
    }

    enum CandidateState {
        PENDING("PENDING"), ACCEPTED("ACCEPTED"), REJECTED("REJECTED"), EXPIRED("EXPIRED");
        private final String code;
        CandidateState(String code) { this.code = code; }
        static CandidateState read(String code) {
            return Arrays.stream(values()).filter(state -> state.code.equals(code)).findFirst().orElseThrow(() -> new Rejected(409));
        }
    }

    enum ReviewAction {
        ACCEPT("ACCEPT"), REJECT("REJECT");
        private final String code;
        ReviewAction(String code) { this.code = code; }
        static ReviewAction read(String code) {
            return Arrays.stream(values()).filter(action -> action.code.equals(code)).findFirst().orElseThrow(() -> new Rejected(400));
        }
    }

    record Review(ReviewAction action, String text, Integer validDays, Reference replace) {
        byte[] digest() {
            return AssistantMemoryLanguage.sha256(action.code + "\n" + validDays + "\n"
                    + (replace == null ? "" : replace.id() + "@" + replace.revision()) + "\n" + text);
        }
    }

    record Settings(boolean available, boolean enabled, long revision) {}
    record Candidate(String id, MemoryCategory category, String text, Source source, LocalDateTime expiresAt, Reference conflict) {
        static Candidate from(CandidateRow row) {
            return new Candidate(row.id(), MemoryCategory.read(row.category()), row.body(),
                    new Source(row.sourceSessionId(), row.sourceTurnId()), row.expiresAt(), reference(row.conflictId(), row.conflictRevision()));
        }
    }
    record ReviewReceipt(String state, Reference reference) {}
    record Match(AssistantPersonalMemory.Entry entry, long revision) {}
    private record Scored(AssistantPersonalMemorySql.Row row, int score) {}
}
