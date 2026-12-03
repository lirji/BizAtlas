package bizatlas.v2.production.application;

/** 本地身份绑定保留签发者及主体，跨服务复核继续使用原调用者凭证。 */
public record DraftCaller(String issuer, String subject, String token, boolean externalDraftAuthorized) {
    /** 不涉及模型的入口默认不给外部起草权限。 */
    public DraftCaller(String issuer, String subject, String token) {
        this(issuer, subject, token, false);
    }
}
