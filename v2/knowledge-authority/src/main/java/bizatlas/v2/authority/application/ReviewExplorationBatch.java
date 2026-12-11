package bizatlas.v2.authority.application;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.SystemException;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.application.GovernanceRepository.ReviewDuty;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 参考空间探索批次的预览与具名审核，批准仅产生冻结输入的审核回执。 */
@Service
@ConditionalOnProperty(prefix = "bizatlas.authority.batch-release", name = "enabled", havingValue = "true")
public class ReviewExplorationBatch {
    public static final int INPUT_LIMIT_BYTES = BatchManifest.MAX_PAYLOAD_BYTES;
    private static final HexFormat SHA256 = HexFormat.of();
    private static final String SUBMITTED = "SUBMITTED";
    private static final String APPROVED = "APPROVED";
    private static final String REJECTED = "REJECTED";
    private static final int MAX_REASON_LENGTH = 500;
    private static final int MAX_QUALITY_REPORT_LENGTH = 4000;
    private static final String SEQUENCE_ALREADY_ISSUED = "SEQUENCE_ALREADY_ISSUED";
    private final GovernanceRepository governance;
    private final MembershipRepository policy;
    private final BatchReviewStore store;
    private final ObjectMapper json;
    private final ReviewMode deploymentMode;
    private final String personalOwner;

    public ReviewExplorationBatch(GovernanceRepository governance, MembershipRepository policy,
                                  BatchReviewStore store, ObjectMapper json,
                                  @Value("${bizatlas.authority.batch-release.review-mode:ENTERPRISE}") ReviewMode deploymentMode,
                                  @Value("${bizatlas.authority.batch-release.personal-owner-person-key:}") String personalOwner) {
        if (deploymentMode == ReviewMode.PERSONAL && (personalOwner.isBlank() || personalOwner.length() > 191
                || personalOwner.chars().anyMatch(Character::isISOControl))) {
            throw new SystemException(PublicationErrorCode.INVALID_BATCH_REVIEW_CONFIGURATION);
        }
        this.governance = governance;
        this.policy = policy;
        this.store = store;
        this.json = json;
        this.deploymentMode = deploymentMode;
        this.personalOwner = personalOwner;
    }

    /** 比对当前探索基线并返回候选摘要。逐项校验只针对送审传输结构。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
    public Preview preview(IdentitySubject caller, byte[] payload) {
        long epoch = policy.snapshotEpoch();
        var actor = actor(caller, ReviewDuty.SUBMIT);
        var manifest = BatchManifest.inspect(json, payload);
        Long current = store.current(actor);
        var issues = new ArrayList<>(manifest.issues().stream().map(issue -> new Issue(issue.path(), issue.code())).toList());
        if (manifest.candidate() > 0 && manifest.candidate() <= store.highestIssued(actor)) {
            issues.add(new Issue("candidateRelease", SEQUENCE_ALREADY_ISSUED));
        }
        requireCurrentPolicy(epoch);
        var counts = manifest.counts();
        return new Preview(current, manifest.base(), manifest.candidate(), SHA256.formatHex(manifest.sha()),
                counts.cards(), counts.sources(), counts.relations(), counts.packages(), counts.media(),
                current != null && current == manifest.base() && issues.isEmpty(), List.copyOf(issues));
    }

    /** 锁定权限与发行基准后持久化字节；同请求键只接受同一份候选。 */
    @Transactional(timeout = 12)
    public Receipt submit(IdentitySubject caller, UUID key, String confirmedSha, byte[] payload) {
        var manifest = BatchManifest.inspect(json, payload);
        if (!manifest.issues().isEmpty() || !MessageDigest.isEqual(digest(confirmedSha), manifest.sha())) {
            throw rejected(PublicationErrorCode.INVALID_BATCH);
        }
        governance.lockPolicy();
        var actor = actor(caller, ReviewDuty.SUBMIT);
        var existing = store.bySubmission(actor, key.toString());
        if (existing != null) {
            requireMatch(existing, manifest.sha());
            return receipt(existing);
        }
        if (!hasCurrentBase(actor, manifest.base(), manifest.candidate())) throw rejected(PublicationErrorCode.CONFLICT);
        long id = store.add(actor, key.toString(), manifest.base(), manifest.candidate(), manifest.sha(), payload);
        return new Receipt(id, manifest.base(), manifest.candidate(), confirmedSha, SUBMITTED,
                deploymentMode.code(), null, false, false);
    }

    /** 冻结正文通过专用审核入口披露，避免从普通知识读取路径取到候选。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
    public byte[] payload(IdentitySubject caller, long id) {
        long epoch = policy.snapshotEpoch();
        var bytes = store.payload(actor(caller, ReviewDuty.READ), id);
        requireCurrentPolicy(epoch);
        if (bytes == null || bytes.length > INPUT_LIMIT_BYTES) throw rejected(PublicationErrorCode.MISSING);
        return bytes;
    }

    /** 按空间级职责读取批次状态，不披露审核人私有身份字段。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
    public Receipt status(IdentitySubject caller, long id, boolean canDecide, boolean canPublish) {
        long epoch = policy.snapshotEpoch();
        var entry = entry(actor(caller, ReviewDuty.READ), id);
        var admin = deploymentMode == ReviewMode.PERSONAL && (canDecide || canPublish)
                ? governance.administrator(caller) : null;
        boolean personalOwnerAllowed = isPersonalOwner(admin, entry);
        var result = receipt(entry, personalOwnerAllowed && SUBMITTED.equals(entry.status()) && canDecide,
                personalOwnerAllowed && canPublish && isPersonal(entry) && store.hasActivePersonalConfirmer(admin, id));
        requireCurrentPolicy(epoch);
        return result;
    }

    /** 在调用者持有策略锁的事务内核对发布职责，以及本次使用的已批准精确输入。 */
    Approved approvalForRehearsal(IdentitySubject caller, long id, String sha) {
        var actor = actor(caller, ReviewDuty.PUBLISH);
        var entry = confirmed(actor, id, sha);
        if (isPersonal(entry)) requirePersonalRelease(caller, actor, entry);
        return approval(actor, entry, false);
    }

    /** 原生放行前必须重新确认冻结审核人的授权及自然人隔离。 */
    Approved approvalForRelease(Administrator actor, BatchReviewStore.Entry entry) {
        return approval(actor, entry, true);
    }

    private Approved approval(Administrator actor, BatchReviewStore.Entry entry, boolean activeReviewerRequired) {
        if (!APPROVED.equals(entry.status()) || !hasCurrentBase(actor, entry.baseSequence(), entry.candidateSequence())
                || (!isPersonal(entry) && !ReviewMode.ENTERPRISE.code().equals(entry.reviewMode()))
                || (!isPersonal(entry) && activeReviewerRequired && !store.hasActiveReviewer(actor, entry.id()))) {
            throw rejected(PublicationErrorCode.CONFLICT);
        }
        var inspected = validatedManifest(actor, entry);
        return new Approved(actor, entry.baseSequence(), entry.candidateSequence(), inspected.document());
    }

    /** 个人决定仅在当前部署、原提交人及管理员权限都有效时参与准备或发行，也覆盖原命令回执重放。 */
    void requirePersonalRelease(IdentitySubject caller, Administrator actor, BatchReviewStore.Entry entry) {
        if (!Objects.equals(actor, governance.administrator(caller)) || !isPersonalOwner(actor, entry)) {
            throw rejected(PublicationErrorCode.FORBIDDEN);
        }
        if (!store.hasActivePersonalConfirmer(actor, entry.id())) throw rejected(PublicationErrorCode.CONFLICT);
    }

    /** 审核人在同一策略锁下复核摘要、基准和实际自然人身份。 */
    @Transactional(timeout = 12)
    public Receipt decide(IdentitySubject caller, long id, UUID key, String sha, String action, String reason,
                          String requestedMode, Boolean confirmPersonalReview, QualityCheck qualityCheck) {
        byte[] confirmed = digest(sha);
        String status = switch (action == null ? "" : action) {
            case APPROVED -> APPROVED;
            case REJECTED -> REJECTED;
            default -> throw rejected(PublicationErrorCode.INVALID_DECISION);
        };
        if (reason == null || reason.isBlank() || reason.length() > MAX_REASON_LENGTH || reason.chars().anyMatch(Character::isISOControl)) {
            throw rejected(PublicationErrorCode.INVALID_DECISION);
        }
        var mode = ReviewMode.requested(requestedMode);
        validateDecisionMode(mode, confirmed, confirmPersonalReview, qualityCheck);
        governance.lockPolicy();
        var actor = actor(caller, ReviewDuty.DECIDE);
        if (mode == ReviewMode.PERSONAL && !Objects.equals(actor, governance.administrator(caller))) {
            throw rejected(PublicationErrorCode.FORBIDDEN);
        }
        String report = qualityCheck == null ? null : qualityCheck.report();
        var earlier = store.byDecision(actor, key.toString());
        if (earlier != null) {
            requireMatch(earlier, confirmed);
            if (earlier.id() != id || !status.equals(earlier.status()) || !reason.equals(earlier.reviewReason())
                    || !mode.code().equals(earlier.reviewMode()) || !Objects.equals(report, earlier.personalQualityReport())) {
                throw rejected(PublicationErrorCode.CONFLICT);
            }
            requireDecider(actor, earlier, mode);
            return receipt(earlier);
        }
        var entry = entry(actor, id);
        requireMatch(entry, confirmed);
        requireDecider(actor, entry, mode);
        if (APPROVED.equals(status) && !hasCurrentBase(actor, entry.baseSequence(), entry.candidateSequence())) {
            throw rejected(PublicationErrorCode.CONFLICT);
        }
        boolean decided;
        if (mode == ReviewMode.PERSONAL) {
            validatedManifest(actor, entry);
            decided = store.decidePersonally(actor, id, key.toString(), status, reason, confirmed, report);
        } else {
            decided = store.decide(actor, id, key.toString(), status, reason);
        }
        if (!decided) throw rejected(PublicationErrorCode.CONFLICT);
        return new Receipt(id, entry.baseSequence(), entry.candidateSequence(), sha, status,
                deploymentMode.code(), mode.code(), false, false);
    }

    private void requireDecider(Administrator actor, BatchReviewStore.Entry entry, ReviewMode mode) {
        if (mode == ReviewMode.PERSONAL ? !isPersonalOwner(actor, entry) : entry.authorPersonKey().equals(actor.personKey())) {
            throw rejected(PublicationErrorCode.FORBIDDEN);
        }
    }

    private void validateDecisionMode(ReviewMode mode, byte[] confirmed, Boolean acknowledged, QualityCheck quality) {
        if (mode == ReviewMode.ENTERPRISE) {
            if (acknowledged != null || quality != null) throw rejected(PublicationErrorCode.INVALID_DECISION);
            return;
        }
        if (deploymentMode != ReviewMode.PERSONAL) throw rejected(PublicationErrorCode.FORBIDDEN);
        if (!Boolean.TRUE.equals(acknowledged) || quality == null || !Integer.valueOf(0).equals(quality.blockingIssues())
                || quality.report() == null || quality.report().isBlank() || quality.report().length() > MAX_QUALITY_REPORT_LENGTH
                || quality.report().chars().anyMatch(value -> Character.isISOControl(value)
                        && value != '\n' && value != '\r' && value != '\t')) {
            throw rejected(PublicationErrorCode.INVALID_DECISION);
        }
        if (!MessageDigest.isEqual(confirmed, digest(quality.manifestSha256()))) {
            throw rejected(PublicationErrorCode.CONFLICT);
        }
    }

    private boolean isPersonalOwner(Administrator actor, BatchReviewStore.Entry entry) {
        return deploymentMode == ReviewMode.PERSONAL && actor != null
                && personalOwner.equals(actor.personKey()) && personalOwner.equals(entry.authorPersonKey());
    }

    static boolean isPersonal(BatchReviewStore.Entry entry) {
        return ReviewMode.PERSONAL.code().equals(entry.reviewMode());
    }

    private BatchManifest validatedManifest(Administrator actor, BatchReviewStore.Entry entry) {
        byte[] payload = store.payload(actor, entry.id());
        if (payload == null) throw rejected(PublicationErrorCode.MISSING);
        var inspected = BatchManifest.inspect(json, payload);
        requireMatch(entry, inspected.sha());
        if (!inspected.issues().isEmpty()) throw rejected(PublicationErrorCode.INVALID_BATCH);
        return inspected;
    }

    Administrator actor(IdentitySubject caller, ReviewDuty duty) {
        var actor = governance.reviewActor(caller, null, duty, true);
        if (actor == null) throw rejected(PublicationErrorCode.FORBIDDEN);
        return actor;
    }

    private void requireCurrentPolicy(long epoch) {
        if (policy.currentEpoch() != epoch) throw rejected(PublicationErrorCode.UNAVAILABLE);
    }

    private boolean hasCurrentBase(Administrator actor, long base, long candidate) {
        return Objects.equals(store.current(actor), base) && candidate > store.highestIssued(actor);
    }

    private BatchReviewStore.Entry entry(Administrator actor, long id) {
        var found = store.byId(actor, id);
        if (found == null) throw rejected(PublicationErrorCode.MISSING);
        return found;
    }

    /** 读取冻结批次及匹配摘要，供调度、发行或撤回命令使用。 */
    BatchReviewStore.Entry confirmed(Administrator actor, long id, String sha) {
        var entry = entry(actor, id);
        requireMatch(entry, digest(sha));
        return entry;
    }

    private static byte[] digest(String sha) {
        if (sha == null || !sha.matches("[a-f0-9]{64}")) throw rejected(PublicationErrorCode.INVALID_BATCH);
        return SHA256.parseHex(sha);
    }

    private static void requireMatch(BatchReviewStore.Entry entry, byte[] expected) {
        if (!MessageDigest.isEqual(entry.payloadSha(), expected)) throw rejected(PublicationErrorCode.CONFLICT);
    }

    private Receipt receipt(BatchReviewStore.Entry entry) {
        return receipt(entry, false, false);
    }

    private Receipt receipt(BatchReviewStore.Entry entry, boolean canReview, boolean canPublish) {
        return new Receipt(entry.id(), entry.baseSequence(), entry.candidateSequence(),
                SHA256.formatHex(entry.payloadSha()), entry.status(), deploymentMode.code(), entry.reviewMode(), canReview, canPublish);
    }

    private static BusinessException rejected(PublicationErrorCode code) {
        return new BusinessException(code);
    }

    public record Issue(String path, String code) {}
    public record Preview(Long currentRelease, long baseRelease, long candidateRelease, String sha256, int cards,
                          int sources, int relations, int packages, int media, boolean canSubmit, List<Issue> issues) {}
    public record Receipt(long id, long baseRelease, long candidateRelease, String sha256, String status,
                          String deploymentMode, String reviewMode, boolean mayPersonallyReview, boolean mayPersonallyPublish) {}
    /** 本人提交的 AI 辅助检查材料与候选摘要，来源为人工声明。 */
    public record QualityCheck(String manifestSha256, String report, Integer blockingIssues) {}

    /** 对外与数据库均使用显式稳定代码，部署未选个人模式时继续适用企业独立复核。 */
    public enum ReviewMode {
        ENTERPRISE("ENTERPRISE"),
        PERSONAL("PERSONAL");

        private final String code;

        ReviewMode(String code) { this.code = code; }

        public String code() { return code; }

        static ReviewMode requested(String mode) {
            if (mode == null || ENTERPRISE.code.equals(mode)) return ENTERPRISE;
            if (PERSONAL.code.equals(mode)) return PERSONAL;
            throw rejected(PublicationErrorCode.INVALID_DECISION);
        }
    }
    record Approved(Administrator actor, long baseRelease, long candidateRelease, JsonNode payload) {}
}
