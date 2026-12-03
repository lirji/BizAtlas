package bizatlas.v2.authority.domain;

import bizatlas.contract.error.ValidationException;

/** 使用目的沿用已发布编码。正式用途始终绑定正式发行。 */
public enum ReadingPurpose {
    EXPLORATION("EXPLORATION", Channel.EXPLORE),
    RESEARCH("RESEARCH", Channel.EXPLORE),
    DESIGN_REFERENCE("DESIGN_REFERENCE", Channel.EXPLORE),
    SYSTEM_PLAN("SYSTEM_PLAN", Channel.FORMAL),
    FORMAL_REVIEW("FORMAL_REVIEW", Channel.FORMAL);

    private final String code;
    private final Channel channel;

    ReadingPurpose(String code, Channel channel) {
        this.code = code;
        this.channel = channel;
    }

    public String code() { return code; }
    public String channel() { return channel.code; }
    public boolean formal() { return channel == Channel.FORMAL; }

    /** 缺省延续探索读取。未知用途拒绝，避免意外降级到探索。 */
    public static ReadingPurpose parse(String raw) {
        if (raw == null) return EXPLORATION;
        for (var value : values()) {
            if (value.code.equals(raw)) return value;
        }
        throw new ValidationException(KnowledgeErrorCode.INVALID_USE_PURPOSE);
    }

    private enum Channel {
        EXPLORE("EXPLORE"), FORMAL("FORMAL");
        private final String code;
        Channel(String code) { this.code = code; }
    }
}
