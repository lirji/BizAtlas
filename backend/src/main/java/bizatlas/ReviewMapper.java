package bizatlas;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** 草稿审阅、发行快照与版本附件的数据库边界。 */
@Mapper
interface ReviewMapper {
    record ReviewRow(long id, long author, String draft, long revision, String payload, String assetIds, String status,
                     String reason, Long vid, String stableId, Long version, Long release, String authorPerson) {}

    List<ReviewRow> queue(@Param("space") long space);
    List<ReviewRow> drafts(@Param("scope") EditorMapper.Target scope);
    ReviewRow review(@Param("space") long space, @Param("id") long id);
    Long matching(@Param("scope") EditorMapper.Target scope, @Param("sha") byte[] sha);
    int submit(@Param("scope") EditorMapper.Target scope, @Param("revision") long revision, @Param("sha") byte[] sha,
               @Param("payload") String payload, @Param("assets") String assets);
    int transition(@Param("space") long space, @Param("id") long id, @Param("from") String from,
                   @Param("to") String to, @Param("reason") String reason);
    int linkRelease(@Param("space") long space, @Param("id") long id, @Param("vid") long vid, @Param("manifest") long manifest);
    int withdraw(@Param("vid") long vid);
    List<EditorMapper.ImageRow> assets(@Param("space") long space, @Param("vid") long vid);
    EditorMapper.Binary asset(@Param("space") long space, @Param("vid") long vid, @Param("asset") String asset);
    ReviewRow released(@Param("space") long space, @Param("vid") long vid);
    Map<String, Object> origin(@Param("space") long space, @Param("vid") long vid);
    int auditDecision(@Param("space") long space, @Param("actor") long actor, @Param("draft") String draft,
                      @Param("id") long id, @Param("action") String action, @Param("reason") String reason);
    Long editorItem(@Param("space") long space, @Param("stable") String stable);
    Map<String, Object> currentMember(@Param("manifest") long manifest, @Param("item") long item);
    Long lastVersion(@Param("item") long item);
    int copyCards(@Param("from") long from, @Param("to") long to, @Param("exclude") Long exclude, @Param("online") boolean online);
    int copyRelations(@Param("from") long from, @Param("to") long to);
    int copyCollections(@Param("from") long from, @Param("to") long to);
}
