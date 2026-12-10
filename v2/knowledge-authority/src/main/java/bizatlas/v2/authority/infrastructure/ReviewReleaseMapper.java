package bizatlas.v2.authority.infrastructure;

import bizatlas.draft.DraftContent;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.application.PublishedReviewStore.Candidate;
import bizatlas.v2.authority.application.PublishedReviewStore.Head;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 知识版本和探索清单的精确安装操作。 */
@Mapper
interface ReviewReleaseMapper {
    Candidate candidate(@Param("actor") Administrator actor, @Param("reviewId") long reviewId);
    Head head(@Param("actor") Administrator actor, @Param("channel") String channel);
    long nextOnlineSequence(@Param("actor") Administrator actor, @Param("channel") String channel,
                            @Param("floor") long floor);
    boolean validBase(@Param("actor") Administrator actor, @Param("c") Candidate candidate,
                      @Param("channel") String channel, @Param("type") String type);
    Item item(@Param("actor") Administrator actor, @Param("stable") String stable, @Param("head") long head,
              @Param("candidate") Candidate candidate);
    int insertItem(@Param("actor") Administrator actor, @Param("stable") String stable, @Param("type") String type,
                   @Param("generated") GeneratedId generated);
    int insertVersion(@Param("row") VersionRow row, @Param("generated") GeneratedId generated);
    void facets(@Param("versionId") long versionId, @Param("taxonomy") long taxonomy, @Param("content") DraftContent content);
    int search(@Param("versionId") long versionId, @Param("title") String title, @Param("searchText") String searchText,
               @Param("sha") byte[] sha);
    int manifest(@Param("actor") Administrator actor, @Param("channel") String channel, @Param("taxonomy") long taxonomy,
                 @Param("sequence") long sequence, @Param("generated") GeneratedId generated);
    void copyCards(@Param("from") long from, @Param("to") long to, @Param("exceptItem") long exceptItem);
    void copyRelations(@Param("from") long from, @Param("to") long to);
    void copyCollections(@Param("from") long from, @Param("to") long to, @Param("replaceCatalog") boolean replaceCatalog);
    int reviseCatalog(@Param("actor") Administrator actor, @Param("from") long from, @Param("payload") String payload,
                      @Param("generated") GeneratedId generated);
    int includeCatalog(@Param("manifest") long manifest, @Param("catalog") long catalog);
    int include(@Param("manifest") long manifest, @Param("item") long item, @Param("versionId") long versionId);
    int linkReview(@Param("actor") Administrator actor, @Param("reviewId") long reviewId, @Param("manifest") long manifest,
                   @Param("versionId") long versionId);
    int selectHead(@Param("actor") Administrator actor, @Param("channel") String channel, @Param("from") long from,
                   @Param("to") long to);

    record Item(long itemId, Long latestVersion, Long headVersionId, String type, boolean sameDraft) {}
    record VersionRow(long item, long version, long taxonomy, long author, DraftContent content, String body,
                      String classification, String origin, byte[] sha) {}

    final class GeneratedId {
        private long id;

        public long getId() { return id; }
        public void setId(long id) { this.id = id; }
    }
}
