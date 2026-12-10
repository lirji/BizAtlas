package bizatlas.v2.authority.application;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import bizatlas.contract.error.BusinessException;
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
    private static final String SEQUENCE_ALREADY_ISSUED = "SEQUENCE_ALREADY_ISSUED";
    private final GovernanceRepository governance;
    private final MembershipRepository policy;
    private final BatchReviewStore store;
    private final ObjectMapper json;

    public ReviewExplorationBatch(GovernanceRepository governance, MembershipRepository policy,
                                  BatchReviewStore store, ObjectMapper json) {
        this.governance = governance;
        this.policy = policy;
        this.store = store;
        this.json = json;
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
        return new Receipt(id, manifest.base(), manifest.candidate(), confirmedSha, SUBMITTED);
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
    public Receipt status(IdentitySubject caller, long id) {
        long epoch = policy.snapshotEpoch();
        var result = receipt(entry(actor(caller, ReviewDuty.READ), id));
        requireCurrentPolicy(epoch);
        return result;
    }

    /** 在调用者持有策略锁的事务内核对发布职责，以及本次使用的已批准精确输入。 */
    Approved approvalForRehearsal(IdentitySubject caller, long id, String sha) {
        return approval(actor(caller, ReviewDuty.PUBLISH), id, sha, false);
    }

    /** 原生放行前必须重新确认冻结审核人的授权及自然人隔离。 */
    Approved approvalForRelease(Administrator actor, long id, String sha) {
        return approval(actor, id, sha, true);
    }

    private Approved approval(Administrator actor, long id, String sha, boolean activeReviewerRequired) {
        var entry = confirmed(actor, id, sha);
        if (!APPROVED.equals(entry.status()) || !hasCurrentBase(actor, entry.baseSequence(), entry.candidateSequence())
                || activeReviewerRequired && !store.hasActiveReviewer(actor, id)) {
            throw rejected(PublicationErrorCode.CONFLICT);
        }
        byte[] payload = store.payload(actor, id);
        if (payload == null) throw rejected(PublicationErrorCode.MISSING);
        var inspected = BatchManifest.inspect(json, payload);
        requireMatch(entry, inspected.sha());
        if (!inspected.issues().isEmpty()) throw rejected(PublicationErrorCode.INVALID_BATCH);
        return new Approved(actor, entry.baseSequence(), entry.candidateSequence(), inspected.document());
    }

    /** 审核人在同一策略锁下复核摘要、基准和实际自然人身份。 */
    @Transactional(timeout = 12)
    public Receipt decide(IdentitySubject caller, long id, UUID key, String sha, String action, String reason) {
        byte[] confirmed = digest(sha);
        String status = switch (action == null ? "" : action) {
            case APPROVED -> APPROVED;
            case REJECTED -> REJECTED;
            default -> throw rejected(PublicationErrorCode.INVALID_DECISION);
        };
        if (reason == null || reason.isBlank() || reason.length() > MAX_REASON_LENGTH || reason.chars().anyMatch(Character::isISOControl)) {
            throw rejected(PublicationErrorCode.INVALID_DECISION);
        }
        governance.lockPolicy();
        var actor = actor(caller, ReviewDuty.DECIDE);
        var earlier = store.byDecision(actor, key.toString());
        if (earlier != null) {
            requireMatch(earlier, confirmed);
            if (earlier.id() != id || !status.equals(earlier.status()) || !reason.equals(earlier.reviewReason())) {
                throw rejected(PublicationErrorCode.CONFLICT);
            }
            return receipt(earlier);
        }
        var entry = entry(actor, id);
        requireMatch(entry, confirmed);
        if (entry.authorPersonKey().equals(actor.personKey())) throw rejected(PublicationErrorCode.FORBIDDEN);
        if (APPROVED.equals(status) && !hasCurrentBase(actor, entry.baseSequence(), entry.candidateSequence())
                || !store.decide(actor, id, key.toString(), status, reason)) {
            throw rejected(PublicationErrorCode.CONFLICT);
        }
        return new Receipt(id, entry.baseSequence(), entry.candidateSequence(), sha, status);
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

    private static Receipt receipt(BatchReviewStore.Entry entry) {
        return new Receipt(entry.id(), entry.baseSequence(), entry.candidateSequence(),
                SHA256.formatHex(entry.payloadSha()), entry.status());
    }

    private static BusinessException rejected(PublicationErrorCode code) {
        return new BusinessException(code);
    }

    public record Issue(String path, String code) {}
    public record Preview(Long currentRelease, long baseRelease, long candidateRelease, String sha256, int cards,
                          int sources, int relations, int packages, int media, boolean canSubmit, List<Issue> issues) {}
    public record Receipt(long id, long baseRelease, long candidateRelease, String sha256, String status) {}
    record Approved(Administrator actor, long baseRelease, long candidateRelease, JsonNode payload) {}
}
