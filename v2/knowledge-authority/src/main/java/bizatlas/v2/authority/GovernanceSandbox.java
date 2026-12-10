package bizatlas.v2.authority;

import bizatlas.contract.error.ValidationException;

/** 治理演练的写入口与消息投递只操作明确命名的隔离数据库。 */
public final class GovernanceSandbox {
    private GovernanceSandbox() {}

    public static void requireDatabase(String jdbc) {
        if (!jdbc.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{1,5}/bizatlas_v2_governance_sandbox_[a-z0-9_]+(\\?connectionTimeZone=UTC)?")) {
            throw new ValidationException(GovernanceRelayErrorCode.DATABASE_NOT_ISOLATED);
        }
    }

    /** 回滚装配仍会消耗自增号，只允许显式命名的独立演练数据库。 */
    public static void requireBatchRehearsalDatabase(String jdbc) {
        if (!jdbc.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{1,5}/bizatlas_v2_governance_sandbox_batch_rehearsal_[a-z0-9_]+(\\?connectionTimeZone=UTC)?")) {
            throw new ValidationException(GovernanceRelayErrorCode.DATABASE_NOT_ISOLATED);
        }
    }
}
