package bizatlas.v2.search;

import java.io.IOException;
import java.util.List;

/** 同一冻结参考发行的召回策略可按固定题集比较。 */
interface SearchProvider {
    /** 从受控投影召回。需要回源时，将已经验证的调用者令牌交由权威服务再次验证。 */
    List<String> findModuleKeys(String text, String topic, int limit, String callerToken, boolean externalEmbeddingAllowed)
            throws IOException;
}
