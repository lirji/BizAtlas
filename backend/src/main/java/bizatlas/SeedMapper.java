package bizatlas;

import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 只允许初始化器按固定列写入已验证数据。主键由数据库生成。 */
@Mapper
interface SeedMapper {
    String receipt(@Param("version") long version);
    Long headSequence(@Param("space") long space);
    Long accountId(@Param("login") String login);
    Map<String, Object> existingSource(@Param("space") long space, @Param("key") String key);
    Map<String, Object> existingItem(@Param("space") long space, @Param("key") String key);
    Map<String, Object> existingCard(@Param("item") long item, @Param("version") long version);
    Map<String, Object> existingRelation(@Param("space") long space, @Param("key") String key, @Param("version") long version);
    Map<String, Object> existingCollection(@Param("space") long space, @Param("key") String key, @Param("version") long version);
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
