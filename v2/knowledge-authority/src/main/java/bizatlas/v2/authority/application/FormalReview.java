package bizatlas.v2.authority.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.SystemException;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.application.FormalReviewStore.Candidate;
import bizatlas.v2.authority.application.FormalReviewStore.Evidence;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.application.GovernanceRepository.ReviewDuty;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;

/** 在已轻审的精确知识上独立复核许可证据，再显式提交正式发行。 */
@Service
@ConditionalOnProperty(prefix = "bizatlas.authority.governance", name = "enabled", havingValue = "true")
public class FormalReview {
    private static final String DRAFT = "DRAFT";
    private static final String VERIFIED = "E2";
    private static final String SUPPORTS = "SUPPORTS";
    private static final String CONTEXT = "CONTEXT";
    /** 查询和状态变更共享策略锁。写事务另留同库复制清单及写审计的时间，单位为秒。 */
    private static final int STATUS_TIMEOUT_SECONDS = 8;
    private static final int COMMAND_TIMEOUT_SECONDS = 12;
    private static final int MAX_EVIDENCE_ROWS = 500;
    private final GovernanceRepository governance;
    private final FormalReviewStore store;
    private final ObjectMapper json;

    public FormalReview(GovernanceRepository governance, FormalReviewStore store, ObjectMapper json) {
        this.governance = governance;
        this.store = store;
        this.json = json;
    }

    /** 管理端读取当前提交资格及公开证据，展示范围随当前许可重新计算。 */
    @Transactional(timeout = STATUS_TIMEOUT_SECONDS)
    public Status status(IdentitySubject caller, long reviewId, boolean submitter, boolean reviewer, boolean publisher,
                         FormalComposition.Selection selection) {
        governance.lockPolicy();
        var actor = actor(caller, reviewId, ReviewDuty.READ, selection != null);
        var candidate = candidate(actor, reviewId);
        Long sequence = store.publishedSequence(actor, candidate.versionId());
        var evidence = store.evidence(actor, candidate.versionId());
        var composition = selection == null ? null : store.composition(actor, candidate, selection);
        boolean evidenceReady = qualified(evidence) && qualified(selection, composition);
        boolean candidateReady = candidate.current() && DRAFT.equals(candidate.state()) && evidenceReady;
        String digest = candidateReady ? fingerprint(evidence, composition) : null;
        var latest = store.currentSubmission(actor, reviewId, Action.SUBMIT.code);
        var submission = matchingSubmission(latest, composition, digest);
        boolean needsSubmission = selection != null && submission == null;
        boolean blockedSingle = selection == null && latest != null;
        boolean approved = candidateReady && !needsSubmission && !blockedSingle
                && approvedNow(actor, reviewId, approvalDigest(digest, submission));
        boolean canSubmit = submitter && candidateReady && needsSubmission
                && governance.reviewActor(caller, reviewId, ReviewDuty.SUBMIT, true) != null;
        boolean canApprove = reviewer && candidateReady && !approved && !needsSubmission && !blockedSingle
                && independent(actor, candidate, submission)
                && governance.reviewActor(caller, reviewId, ReviewDuty.DECIDE, selection != null) != null;
        boolean canRelease = publisher && approved && governance.reviewActor(caller, reviewId, ReviewDuty.PUBLISH, selection != null) != null
                && store.mayCarryForward(actor, candidate);
        boolean canReadJoint = selection != null || governance.reviewActor(caller, reviewId, ReviewDuty.READ, true) != null;
        return new Status(sequence, evidenceReady, approved, canSubmit, canApprove, canRelease,
                latest == null || !canReadJoint ? null : new Submitted(latest.relation(), latest.bundle(),
                        submittedReferences(latest.additionalRelations()), submittedReferences(latest.additionalBundles())),
                sources(evidence), composition == null ? null : new Assembly(composition.relation().key(),
                composition.relation().version(), composition.relation().source(), composition.relation().target(),
                composition.relation().reason(), composition.relation().conditions(), composition.bundle().key(),
                composition.bundle().version(), composition.bundle().title(), composition.entries(), sources(composition.evidence()),
                composition.additionalRelations().stream().map(RelationView::from).toList(),
                composition.additionalBundles().stream().map(BundleView::from).toList()));
    }

    private List<String> submittedReferences(String value) {
        return value == null ? List.of() : json.readTree(value).valueStream().map(JsonNode::asText).toList();
    }

    /** 串行复核当前身份、证据与审核回执。成功操作可重试并回读同一正式序号。 */
    @Transactional(timeout = COMMAND_TIMEOUT_SECONDS)
    public Receipt execute(IdentitySubject caller, Command command, Action action) {
        governance.lockPolicy();
        var actor = actor(caller, command.reviewId(), action.duty, command.selection() != null);
        byte[] commandBody = command.selection() == null
                ? (action.code + "\n" + command.reviewId() + "\n" + command.reason()).getBytes(StandardCharsets.UTF_8)
                : json.writeValueAsBytes(List.of(action.code, command.reviewId(), command.reason(), command.selection()));
        var digest = sha(commandBody);
        var previous = store.command(actor, action.code, command.key().toString());
        if (previous != null) {
            if (!MessageDigest.isEqual(previous.digest(), digest)) throw rejected(PublicationErrorCode.CONFLICT);
            return new Receipt(command.reviewId(), previous.sequence());
        }

        var candidate = candidate(actor, command.reviewId());
        if (!DRAFT.equals(candidate.state()) || !candidate.current()) throw rejected(PublicationErrorCode.CONFLICT);
        var evidence = store.evidence(actor, candidate.versionId());
        var selection = command.selection();
        var composition = selection == null ? null : store.composition(actor, candidate, selection);
        if (!qualified(evidence) || !qualified(selection, composition)) throw rejected(PublicationErrorCode.FORMAL_EVIDENCE_REQUIRED);
        String fingerprint = fingerprint(evidence, composition);
        var latest = store.currentSubmission(actor, command.reviewId(), Action.SUBMIT.code);
        var submission = matchingSubmission(latest, composition, fingerprint);
        if (latest != null && selection == null) throw rejected(PublicationErrorCode.CONFLICT);
        if (action == Action.SUBMIT) {
            if (selection == null || submission != null) throw rejected(PublicationErrorCode.CONFLICT);
            var receipt = new Receipt(command.reviewId(), null);
            store.audit(actor, command, action, digest, receipt, fingerprint);
            return receipt;
        }
        if (action == Action.APPROVE && !independent(actor, candidate, submission)) throw rejected(PublicationErrorCode.FORBIDDEN);
        if (selection != null && submission == null) throw rejected(PublicationErrorCode.FORMAL_EVIDENCE_REQUIRED);
        String approvedDigest = approvalDigest(fingerprint, submission);
        boolean approved = approvedNow(actor, command.reviewId(), approvedDigest);
        if (action == Action.APPROVE && approved) throw rejected(PublicationErrorCode.CONFLICT);

        Long sequence = null;
        if (action == Action.RELEASE) {
            if (!approved || !store.mayCarryForward(actor, candidate)) {
                throw rejected(PublicationErrorCode.FORMAL_EVIDENCE_REQUIRED);
            }
            sequence = store.publish(actor, candidate, composition, command.reason());
        }
        var receipt = new Receipt(command.reviewId(), sequence);
        store.audit(actor, command, action, digest, receipt, approvedDigest);
        return receipt;
    }

    private static boolean qualified(List<Evidence> evidence) {
        if (evidence.isEmpty() || evidence.size() > MAX_EVIDENCE_ROWS) {
            return false;
        }
        // 每条关键陈述至少有一条授权支持。背景链接无法替代支持，已登记反证必须先处理。
        return evidence.stream().allMatch(row -> VERIFIED.equals(row.level()) && row.readable()
                && (SUPPORTS.equals(row.stance()) || CONTEXT.equals(row.stance())))
                && evidence.stream().filter(row -> SUPPORTS.equals(row.stance())).map(Evidence::claimId).distinct().count()
                == evidence.stream().map(Evidence::claimId).distinct().count();
    }

    private static boolean qualified(FormalComposition.Selection selection, FormalComposition composition) {
        if (selection == null) return true;
        if (composition == null || !qualified(composition.evidence())) return false;
        var trees = Stream.concat(Stream.of(composition.entries()), composition.additionalBundles().stream()
                .map(FormalComposition.BundleEntries::entries)).toList();
        if (trees.stream().mapToInt(List::size).sum() > MAX_EVIDENCE_ROWS || !trees.stream().allMatch(FormalReview::validTree)) {
            return false;
        }
        var members = trees.stream().flatMap(List::stream).filter(item -> item.kind() == FormalComposition.EntryKind.RELATION)
                .map(FormalComposition.Entry::member).collect(Collectors.toSet());
        return Stream.concat(Stream.of(composition.relation()), composition.additionalRelations().stream())
                .allMatch(relation -> members.contains(relation.key() + "@" + relation.version()));
    }

    /** 集合只能包含同一发行的成员，父节点必须是组，循环无法成为可审核的目录。 */
    private static boolean validTree(List<FormalComposition.Entry> tree) {
        if (tree.isEmpty() || !tree.stream().allMatch(FormalComposition.Entry::eligible)) return false;
        var entries = tree.stream().collect(Collectors.toMap(FormalComposition.Entry::key, Function.identity()));
        for (var item : tree) {
            var visited = new HashSet<String>();
            for (String parent = item.parent(); parent != null; parent = entries.get(parent).parent()) {
                var group = entries.get(parent);
                if (group == null || group.kind() != FormalComposition.EntryKind.GROUP || !visited.add(parent)) return false;
            }
        }
        return true;
    }

    private static FormalReviewStore.Submission matchingSubmission(FormalReviewStore.Submission latest,
                                                                    FormalComposition composition, String digest) {
        return composition != null && digest != null && latest != null && digest.equals(latest.evidenceDigest()) ? latest : null;
    }

    private static boolean independent(Administrator actor, Candidate candidate, FormalReviewStore.Submission submission) {
        return !candidate.author().equals(actor.personKey()) && (submission == null || !submission.person().equals(actor.personKey()));
    }

    private static String approvalDigest(String digest, FormalReviewStore.Submission submission) {
        return submission == null ? digest : HexFormat.of().formatHex(sha((submission.id() + "\n" + digest).getBytes(StandardCharsets.UTF_8)));
    }

    private static List<Source> sources(List<Evidence> evidence) {
        return evidence.stream().filter(Evidence::readable).map(row -> new Source(row.key(), row.text(),
                row.title(), row.url(), row.locator(), row.stance())).toList();
    }

    private boolean approvedNow(Administrator actor, long reviewId, String digest) {
        var approval = store.currentApproval(actor, reviewId, Action.APPROVE.code);
        return approval != null && Objects.equals(approval.evidenceDigest(), digest);
    }

    private String fingerprint(List<Evidence> evidence, FormalComposition composition) {
        // 排序稳定的精确来源和定位构成复核输入。证据变更时旧复核不会授予新输入发布资格。
        return HexFormat.of().formatHex(sha(json.writeValueAsBytes(composition == null ? evidence : List.of(evidence, composition))));
    }

    private Administrator actor(IdentitySubject caller, long reviewId, ReviewDuty duty, boolean wholeWorkspace) {
        var actor = governance.reviewActor(caller, reviewId, duty, wholeWorkspace);
        if (actor == null) throw rejected(PublicationErrorCode.FORBIDDEN);
        return actor;
    }

    private Candidate candidate(Administrator actor, long reviewId) {
        var candidate = store.candidate(actor, reviewId);
        if (candidate == null) throw rejected(PublicationErrorCode.MISSING);
        return candidate;
    }

    private static byte[] sha(byte[] value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value);
        } catch (NoSuchAlgorithmException missing) {
            throw new SystemException(PublicationErrorCode.UNAVAILABLE, PublicationErrorCode.UNAVAILABLE.message(), missing);
        }
    }

    private static Rejected rejected(PublicationErrorCode code) {
        return new Rejected(code);
    }

    public enum Action {
        SUBMIT("EDITOR_FORMAL_COMPOSITION_SUBMIT", ReviewDuty.SUBMIT),
        APPROVE("EDITOR_FORMAL_APPROVE", ReviewDuty.DECIDE),
        RELEASE("EDITOR_FORMAL_RELEASE", ReviewDuty.PUBLISH);

        public final String code;
        private final ReviewDuty duty;

        Action(String code, ReviewDuty duty) {
            this.code = code;
            this.duty = duty;
        }
    }

    public record Command(long reviewId, UUID key, String reason, FormalComposition.Selection selection) {
        public Command {
            reason = reason == null ? "" : reason.strip();
            if (reviewId < 1 || key == null || reason.isEmpty() || reason.length() > 1_000) {
                throw new ValidationException(PublicationErrorCode.INVALID_RELEASE);
            }
        }
    }

    public record Status(Long sequence, boolean evidenceReady, boolean approved, boolean maySubmit, boolean mayApprove, boolean mayRelease,
                         Submitted submitted, List<Source> evidence, Assembly composition) {}
    public record Submitted(String relation, String bundle, List<String> additionalRelations, List<String> additionalBundles) {}
    public record Assembly(String relation, long relationVersion, String source, String target, String reason, String conditions,
                           String bundle, long bundleVersion, String title, List<FormalComposition.Entry> entries,
                           List<Source> evidence, List<RelationView> additionalRelations, List<BundleView> additionalBundles) {}
    public record RelationView(String key, long version, String source, String target, String reason, String conditions) {
        static RelationView from(FormalComposition.Relation relation) {
            return new RelationView(relation.key(), relation.version(), relation.source(), relation.target(),
                    relation.reason(), relation.conditions());
        }
    }
    public record BundleView(String key, long version, String title, List<FormalComposition.Entry> entries) {
        static BundleView from(FormalComposition.BundleEntries selection) {
            var bundle = selection.bundle();
            return new BundleView(bundle.key(), bundle.version(), bundle.title(), selection.entries());
        }
    }
    public record Source(String claim, String text, String title, String url, String locator, String stance) {}
    public record Receipt(long reviewId, Long sequence) {}
    public static final class Rejected extends BusinessException {
        public Rejected(PublicationErrorCode code) { super(code); }
    }
}
