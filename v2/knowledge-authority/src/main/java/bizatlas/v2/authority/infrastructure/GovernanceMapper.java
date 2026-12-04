package bizatlas.v2.authority.infrastructure;

import java.util.List;

import bizatlas.v2.authority.application.DecideReview;
import bizatlas.v2.authority.application.GovernanceRepository.Administrator;
import bizatlas.v2.authority.application.GovernanceRepository.Recorded;
import bizatlas.v2.authority.application.GovernanceRepository.RecordedDecision;
import bizatlas.v2.authority.application.GovernanceRepository.Review;
import bizatlas.v2.authority.application.GovernanceRepository.ReviewForDecision;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 治理命令只调用本领域 SQL，并用影响行数保障状态前置条件。 */
@Mapper
interface GovernanceMapper {
    long lockPolicy();
    Administrator administrator(@Param("issuer") byte[] issuer, @Param("subject") byte[] subject,
                                @Param("space") String space);
    Administrator reviewActor(@Param("issuer") byte[] issuer, @Param("subject") byte[] subject,
                              @Param("space") String space, @Param("reviewId") Long reviewId,
                              @Param("roles") List<String> roles, @Param("wholeWorkspace") boolean wholeWorkspace,
                              @Param("domain") String domain);
    Recorded previous(@Param("actor") Administrator actor, @Param("key") String commandKey);
    Recorded previousPrivate(@Param("actor") Administrator actor, @Param("key") String commandKey);
    Review review(@Param("actor") Administrator actor, @Param("reviewId") long reviewId,
                  @Param("channel") String channel);
    int transitionReview(@Param("actor") Administrator actor, @Param("reviewId") long reviewId,
                         @Param("from") String from, @Param("to") String to, @Param("reason") String reason);
    int withdrawVersion(@Param("review") Review review, @Param("state") String state);
    int advancePolicy();
    int addDecision(@Param("actor") Administrator actor, @Param("versionId") long versionId,
                    @Param("decision") String decision, @Param("reason") String reason);
    int audit(@Param("actor") Administrator actor, @Param("key") String key, @Param("digest") byte[] digest,
              @Param("action") String action, @Param("receipt") EventReceipt receipt);
    int outbox(@Param("actor") Administrator actor, @Param("key") String key, @Param("digest") byte[] digest,
               @Param("eventType") String eventType, @Param("receipt") EventReceipt receipt);
    RecordedDecision previousDecision(@Param("actor") Administrator actor, @Param("key") String commandKey);
    ReviewForDecision reviewForDecision(@Param("actor") Administrator actor, @Param("reviewId") long reviewId);
    int auditDecision(@Param("actor") Administrator actor, @Param("key") String key, @Param("digest") byte[] digest,
                      @Param("action") String action, @Param("receipt") DecideReview.Receipt receipt);

    record EventReceipt(String eventId, long reviewId, String knowledgeId, long version, long sequence, long policyEpoch) {}
}
