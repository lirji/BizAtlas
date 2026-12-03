package bizatlas.knowledge;

import java.util.Arrays;

import bizatlas.common.ApiError;

/** 使用目的决定所读的发行通道。导出还需独立校验用途和空间权限。 */
enum UsePurpose {
    EXPLORATION("EXPLORATION", ReleaseChannel.EXPLORE), RESEARCH("RESEARCH", ReleaseChannel.EXPLORE),
    DESIGN_REFERENCE("DESIGN_REFERENCE", ReleaseChannel.EXPLORE), SYSTEM_PLAN("SYSTEM_PLAN", ReleaseChannel.FORMAL),
    FORMAL_REVIEW("FORMAL_REVIEW", ReleaseChannel.FORMAL);

    private final String code;
    private final ReleaseChannel channel;

    UsePurpose(String code, ReleaseChannel channel) {
        this.code = code;
        this.channel = channel;
    }

    String code() { return code; }

    ReleaseChannel channel() { return channel; }

    static UsePurpose fromCode(String raw) {
        return Arrays.stream(values()).filter(purpose -> purpose.code.equals(raw)).findFirst()
                .orElseThrow(() -> ApiError.invalid(KnowledgeErrorCode.INVALID_USE_PURPOSE));
    }
}
