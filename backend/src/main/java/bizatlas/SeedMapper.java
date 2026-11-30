package bizatlas;

import java.util.Map;
import org.apache.ibatis.annotations.Mapper;

/** 只允许初始化器按固定列写入已验证数据。主键由数据库生成。 */
@Mapper
interface SeedMapper {
    String receipt();
    int account(Map<String, Object> row);
    int workspace(Map<String, Object> row);
    int grant(Map<String, Object> row);
    int taxonomy(Map<String, Object> row);
    int term(Map<String, Object> row);
    int alias(Map<String, Object> row);
    int source(Map<String, Object> row);
    int item(Map<String, Object> row);
    int card(Map<String, Object> row);
    int facet(Map<String, Object> row);
    int claim(Map<String, Object> row);
    int evidence(Map<String, Object> row);
    int search(Map<String, Object> row);
    int relation(Map<String, Object> row);
    int collection(Map<String, Object> row);
    int entry(Map<String, Object> row);
    int manifest(Map<String, Object> row);
    int head(Map<String, Object> row);
    int releaseCard(Map<String, Object> row);
    int releaseRelation(Map<String, Object> row);
    int releaseCollection(Map<String, Object> row);
    int decision(Map<String, Object> row);
}
