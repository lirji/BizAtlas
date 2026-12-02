package bizatlas.publication;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 编辑工作态与图片使用同一空间、作者及基线可见性。 */
@Mapper
interface EditorMapper {
    record Target(long space, long actor, String id) {}
    record DraftRow(String id, long revision, String payload, String baseId, Long baseVersion, Long baseRelease) {}
    record ImageRow(String id, String caption, String alt, String reuse, String sourceUrl, String permissionNote) {}
    record Binary(byte[] bytes) {}

    List<DraftRow> drafts(Target target);
    DraftRow draft(Target target);
    boolean draftExists(Target target);
    Long base(@Param("scope") Target target, @Param("card") String card,
              @Param("version") long version, @Param("release") long release, @Param("type") String type);
    int insertDraft(@Param("scope") Target target, @Param("payload") String payload,
                    @Param("base") Long base, @Param("release") Long release);
    int updateDraft(@Param("scope") Target target, @Param("payload") String payload, @Param("revision") long revision);
    List<ImageRow> images(Target target);
    Binary image(@Param("scope") Target target, @Param("asset") String asset);
    Binary imageDigest(@Param("scope") Target target, @Param("asset") String asset);
    int insertImage(@Param("scope") Target target, @Param("image") ImageRow image,
                    @Param("digest") byte[] digest, @Param("bytes") byte[] bytes);
    int audit(@Param("scope") Target target, @Param("action") String action, @Param("result") String result);
}
