package bizatlas.v2.production.application;

import java.util.Set;

/** 生产域声明本地作者身份，并按当前 Authority 授权保护工作稿和工作台。 */
public interface DraftAccess {
    String ALL_DOMAINS = "*";
    /** 显式接入 Authority 后，由实时授权决定成员权限。 */
    boolean live();

    /** 当前账号及工作空间需与本地投影一致。 */
    Permission check(DraftCaller caller, DraftReadStore.Scope scope, Use use);

    /** 工作台任务与工作稿分别检查实时授权。 */
    enum Use { DRAFT, CONTENT_TASK }
    enum Decision { ALLOWED, FORBIDDEN, UNAVAILABLE }

    /** 领域仅来自本次 Authority 回执。全域沿用原有通配编码。 */
    record Permission(Decision decision, Set<String> domains) {
        public static Permission full() { return new Permission(Decision.ALLOWED, Set.of(ALL_DOMAINS)); }
        public static Permission denied(Decision decision) { return new Permission(decision, Set.of()); }
    }
}
