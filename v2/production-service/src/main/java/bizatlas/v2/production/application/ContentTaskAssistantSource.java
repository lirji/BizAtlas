package bizatlas.v2.production.application;

/** 强制从拥有会话的助手服务复核已保存来源，浏览器只提交引用。 */
public interface ContentTaskAssistantSource {
    Proof verify(DraftCaller caller, Pointer pointer);

    record Pointer(String session, String turn, int finding) {}
    record Origin(String session, String turn, int finding, String format, String kind, long sequence, String receiptDigest) {
        public Pointer pointer() { return new Pointer(session, turn, finding); }
    }
    record Proof(Origin origin, long policyEpoch, String text) {}
}
