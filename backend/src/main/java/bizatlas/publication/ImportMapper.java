package bizatlas.publication;

import java.util.List;
import java.util.Map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 按空间及导入人保存批次、预览和独立条目的提交回执。 */
@Mapper
interface ImportMapper {
    record Key(long space, long actor, String batch, long revision) {}
    record Batch(long id, String batchId, long revision, String status, String payload, String plan,
                 String inputHex, String previewHex, String selectionHex, String commitKey) {}
    record Entry(long id, int position, String itemKey, String state, String digestHex, String code, String pointer, String draftId) {}

    Batch batch(Key key);
    Batch byCommand(@Param("scope") Key key, @Param("command") String command);
    List<Entry> items(@Param("batch") long batch);
    Entry prior(@Param("scope") Key key, @Param("item") String item);
    int create(Map<String, Object> values);
    int add(Map<String, Object> values);
    int begin(@Param("id") long id, @Param("command") String command, @Param("selection") byte[] selection, @Param("plan") String plan);
    int save(@Param("id") long id, @Param("state") String state, @Param("code") String code, @Param("draft") String draft);
    int finish(@Param("id") long id, @Param("status") String status);
}
