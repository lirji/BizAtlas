package bizatlas.knowledge;

/** 只有探索和正式两种可读发行，存储及响应使用协议编码。 */
public enum ReleaseChannel {
    EXPLORE("EXPLORE"), FORMAL("FORMAL");

    private final String code;

    ReleaseChannel(String code) { this.code = code; }

    public String code() { return code; }
}
