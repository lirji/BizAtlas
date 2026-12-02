package bizatlas.v2.search;

import java.net.URI;

/** 外发的读取凭据只能到受控服务根地址。本机验收允许显式 IPv4 回环。 */
final class SearchEndpoint {
    private SearchEndpoint() {}

    static boolean isAllowed(URI uri) {
        return uri != null && uri.getHost() != null && uri.getRawUserInfo() == null && uri.getQuery() == null && uri.getFragment() == null
                && (uri.getPath().isEmpty() || "/".equals(uri.getPath()))
                && ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost()));
    }
}
