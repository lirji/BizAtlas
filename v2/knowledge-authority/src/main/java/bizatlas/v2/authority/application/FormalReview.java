package bizatlas.v2.authority.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.SystemException;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.application.FormalReviewStore.Candidate;
import bizatlas.v2.authority.application.FormalReviewStore.Evidence;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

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
    public Status status(IdentitySubject caller, long reviewId, boolean reviewer, boolean publisher) {
        governance.lockPolicy();
        var actor = administrator(caller);
        var candidate = candidate(actor, reviewId);
        Long sequence = store.publishedSequence(actor, candidate.versionId());
        var evidence = store.evidence(actor, candidate.versionId());
        boolean evidenceReady = qualified(evidence);
        boolean candidateReady = candidate.current() && DRAFT.equals(candidate.state()) && evidenceReady;
        boolean approved = candidateReady && approvedNow(actor, reviewId, evidence);
        return new Status(sequence, evidenceReady, approved, reviewer && candidateReady && !approved
                && !candidate.author().equals(actor.personKey()),
                publisher && approved && store.mayCarryForward(actor, candidate),
                evidence.stream().filter(Evidence::readable)
                        .map(evidenceRow -> new Source(evidenceRow.key(), evidenceRow.text(), evidenceRow.title(),
                                evidenceRow.url(), evidenceRow.locator(), evidenceRow.stance())).toList());
    }

    /** 串行复核当前身份、证据与审核回执。成功操作可重试并回读同一正式序号。 */
    @Transactional(timeout = COMMAND_TIMEOUT_SECONDS)
    public Receipt execute(IdentitySubject caller, Command command, Action action) {
        governance.lockPolicy();
        var actor = administrator(caller);
        var digest = sha((action.code + "\n" + command.reviewId() + "\n" + command.reason())
                .getBytes(StandardCharsets.UTF_8));
        var previous = store.command(actor, action.code, command.key().toString());
        if (previous != null) {
            if (!MessageDigest.isEqual(previous.digest(), digest)) throw rejected(PublicationErrorCode.CONFLICT);
            return new Receipt(command.reviewId(), previous.sequence());
        }

        var candidate = candidate(actor, command.reviewId());
        if (action == Action.APPROVE && candidate.author().equals(actor.personKey())) {
            throw rejected(PublicationErrorCode.FORBIDDEN);
        }
        if (!DRAFT.equals(candidate.state()) || !candidate.current()) throw rejected(PublicationErrorCode.CONFLICT);
        var evidence = store.evidence(actor, candidate.versionId());
        if (!qualified(evidence)) throw rejected(PublicationErrorCode.FORMAL_EVIDENCE_REQUIRED);
        boolean approved = approvedNow(actor, command.reviewId(), evidence);
        if (action == Action.APPROVE && approved) throw rejected(PublicationErrorCode.CONFLICT);

        Long sequence = null;
        if (action == Action.RELEASE) {
            if (!approved || !store.mayCarryForward(actor, candidate)) {
                throw rejected(PublicationErrorCode.FORMAL_EVIDENCE_REQUIRED);
            }
            sequence = store.publish(actor, candidate, command.reason());
        }
        var receipt = new Receipt(command.reviewId(), sequence);
        store.audit(actor, command, action, digest, receipt, fingerprint(evidence));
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

    private boolean approvedNow(Administrator actor, long reviewId, List<Evidence> evidence) {
        var approval = store.currentApproval(actor, reviewId, Action.APPROVE.code);
        return approval != null && Objects.equals(approval.evidenceDigest(), fingerprint(evidence));
    }

    private String fingerprint(List<Evidence> evidence) {
        // 排序稳定的精确来源和定位构成复核输入。证据变更时旧复核不会授予新输入发布资格。
        return HexFormat.of().formatHex(sha(json.writeValueAsBytes(evidence)));
    }

    private Administrator administrator(IdentitySubject caller) {
        var actor = governance.administrator(caller);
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
        APPROVE("EDITOR_FORMAL_APPROVE"), RELEASE("EDITOR_FORMAL_RELEASE");
        public final String code;
        Action(String code) { this.code = code; }
    }

    public record Command(long reviewId, UUID key, String reason) {
        public Command {
            reason = reason == null ? "" : reason.strip();
            if (reviewId < 1 || key == null || reason.isEmpty() || reason.length() > 1_000) {
                throw new ValidationException(PublicationErrorCode.INVALID_RELEASE);
            }
        }
    }

    public record Status(Long sequence, boolean evidenceReady, boolean approved, boolean mayApprove, boolean mayRelease,
                         List<Source> evidence) {}
    public record Source(String claim, String text, String title, String url, String locator, String stance) {}
    public record Receipt(long reviewId, Long sequence) {}
    public static final class Rejected extends BusinessException {
        public Rejected(PublicationErrorCode code) { super(code); }
    }
}
