package bizatlas.common;

import java.util.regex.Pattern;

/** 客户端标识使用现有的小写 UUID 格式，避免改变历史资源路径的解析规则。 */
public final class RequestIds {
    private static final Pattern UUID = Pattern.compile("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}");

    private RequestIds() {}

    /** 调用方为自己的无效标识决定对外提示。 */
    public static boolean isUuid(String value) {
        return value != null && UUID.matcher(value).matches();
    }

    /** 草稿、图片和助手历史资源继续使用已有的无效标识响应。 */
    public static String requireResourceUuid(String value) {
        if (!isUuid(value)) throw ApiError.problem(ApiError.Code.INVALID_RESOURCE_ID);
        return value;
    }
}
