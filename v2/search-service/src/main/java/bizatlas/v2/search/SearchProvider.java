package bizatlas.v2.search;

import java.io.IOException;
import java.util.List;

/** 同一冻结参考发行的召回策略可按固定题集比较。 */
interface SearchProvider {
    List<String> findModuleKeys(String text, String topic, int limit) throws IOException;
}
