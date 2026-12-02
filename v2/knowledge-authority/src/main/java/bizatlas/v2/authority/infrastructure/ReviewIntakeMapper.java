package bizatlas.v2.authority.infrastructure;

import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.application.ReviewIntakeSource.Attachment;
import bizatlas.v2.authority.application.ReviewIntakeSource.Base;
import bizatlas.v2.authority.application.ReviewIntakeStore.Saved;
import bizatlas.v2.authority.domain.ReviewSubmission;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 管理治理库中的冻结草稿锚点、素材和送审快照。 */
@Mapper
interface ReviewIntakeMapper {
    Saved previous(@Param("actor") Administrator actor, @Param("key") String key, @Param("action") String action);
    Long matching(@Param("actor") Administrator actor, @Param("draft") String draft, @Param("sha") byte[] snapshotSha);
    boolean activeReview(@Param("actor") Administrator actor, @Param("draft") String draft);
    Long validBase(@Param("actor") Administrator actor, @Param("base") Base base, @Param("type") String type);
    Archived archive(@Param("actor") Administrator actor, @Param("draft") String draft);
    int insertArchive(@Param("actor") Administrator actor, @Param("command") ReviewSubmission command,
                      @Param("baseVersion") Long baseVersion, @Param("baseRelease") Long baseRelease, @Param("payload") String payload);
    int updateArchive(@Param("actor") Administrator actor, @Param("command") ReviewSubmission command,
                      @Param("prior") long priorRevision, @Param("payload") String payload);
    Digest imageDigest(@Param("actor") Administrator actor, @Param("draft") String draft, @Param("asset") String asset);
    int insertImage(@Param("actor") Administrator actor, @Param("draft") String draft,
                    @Param("attachment") Attachment attachment, @Param("sha") byte[] digest);
    int insertReview(@Param("actor") Administrator actor, @Param("command") ReviewSubmission command,
                     @Param("sha") byte[] snapshotSha, @Param("payload") String payload, @Param("assets") String assetIds);
    int audit(@Param("actor") Administrator actor, @Param("command") ReviewSubmission command,
              @Param("key") String key, @Param("digest") byte[] requestDigest, @Param("reviewId") long reviewId,
              @Param("action") String action);

    record Archived(Long versionId, Long baseRelease, long revision, String payload) {}
    record Digest(byte[] sha) {}
}
