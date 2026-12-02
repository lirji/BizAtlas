package bizatlas.v2.authority;

/** 治理演练的写入口与消息投递只操作明确命名的隔离数据库。 */
public final class GovernanceSandbox {
    private GovernanceSandbox() {}

    public static void requireDatabase(String jdbc) {
        if (!jdbc.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]{1,5}/bizatlas_v2_governance_sandbox_[a-z0-9_]+(\\?connectionTimeZone=UTC)?")) {
            throw new IllegalArgumentException("治理写入仅使用专用迁移演练库");
        }
    }
}
