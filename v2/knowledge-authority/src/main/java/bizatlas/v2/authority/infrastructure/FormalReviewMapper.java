package bizatlas.v2.authority.infrastructure;

import java.util.List;

import bizatlas.v2.authority.application.FormalReview;
import bizatlas.v2.authority.application.FormalReviewStore.Approval;
import bizatlas.v2.authority.application.FormalReviewStore.Candidate;
import bizatlas.v2.authority.application.FormalReviewStore.Evidence;
import bizatlas.v2.authority.application.FormalReviewStore.Recorded;
import bizatlas.v2.authority.application.FormalReviewStore.Submission;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 正式发行对同一参考空间执行精确证据查询和带前置状态的写入。 */
@Mapper
interface FormalReviewMapper {
    Candidate candidate(@Param("actor") Administrator actor, @Param("reviewId") long reviewId);
    List<Evidence> evidence(@Param("actor") Administrator actor, @Param("versionId") long versionId);
    Recorded command(@Param("actor") Administrator actor, @Param("action") String action, @Param("key") String key);
    Approval currentApproval(@Param("actor") Administrator actor, @Param("reviewId") long reviewId, @Param("action") String action);
    Submission currentSubmission(@Param("actor") Administrator actor, @Param("reviewId") long reviewId, @Param("action") String action);
    Long publishedSequence(@Param("actor") Administrator actor, @Param("versionId") long versionId, @Param("channel") String channel);
    boolean mayCarryForward(@Param("actor") Administrator actor, @Param("c") Candidate candidate, @Param("channel") String channel);
    Head head(@Param("actor") Administrator actor, @Param("channel") String channel);
    int markPublished(@Param("c") Candidate candidate);
    int firstHead(@Param("actor") Administrator actor, @Param("channel") String channel, @Param("manifest") long manifest);
    int copyActive(@Param("from") long from, @Param("to") long to, @Param("exceptItem") long exceptItem);
    int audit(@Param("actor") Administrator actor, @Param("command") FormalReview.Command command, @Param("action") String action,
              @Param("digest") byte[] digest, @Param("receipt") FormalReview.Receipt receipt,
              @Param("evidenceDigest") String evidenceDigest);

    record Head(long manifest, long sequence) {}
}
