package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ValidationException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/** 审批与退回只处理冻结的送审快照，发行仍由独立治理命令处理。 */
public record ReviewDecision(long reviewId, UUID key, Action action, String reason) {
    private static final String SUBMITTED = "SUBMITTED";

    public ReviewDecision {
        reason = reason == null ? "" : reason.strip();
        if (reviewId < 1 || key == null || action == null || reason.isEmpty() || reason.length() > 1_000) {
            throw new ValidationException(PublicationErrorCode.INVALID_DECISION);
        }
    }

    /** 审核状态和理由同属一个幂等命令。 */
    public byte[] requestDigest() {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest((reviewId + "\n" + action.status + "\n" + reason).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("运行环境未提供 SHA-256", missing);
        }
    }

    /** 已批准的快照可以退回，必须先有送审快照才能批准。 */
    public boolean canApplyTo(String current) {
        return awaitingDecision(current) || (action == Action.REJECT && Action.APPROVE.status.equals(current));
    }

    /** 待决定状态也用来提示审核详情中可执行的批准动作。 */
    public static boolean awaitingDecision(String current) {
        return SUBMITTED.equals(current);
    }

    public enum Action {
        APPROVE("APPROVED", "EDITOR_REVIEW_APPROVE"), REJECT("REJECTED", "EDITOR_REVIEW_REJECT");

        public final String status;
        public final String auditCode;

        Action(String status, String auditCode) {
            this.status = status;
            this.auditCode = auditCode;
        }
    }
}
