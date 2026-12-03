package bizatlas.v2.production.application;

/** 生产域声明本地作者身份，并按当前 Authority 授权保护工作稿和工作台。 */
public interface DraftAccess {
    /** 显式接入 Authority 后，由实时授权决定成员权限。 */
    boolean live();

    /** 当前账号及工作空间需与本地投影一致。 */
    Decision check(DraftCaller caller, DraftReadStore.Scope scope);

    enum Decision { ALLOWED, FORBIDDEN, UNAVAILABLE }
}
