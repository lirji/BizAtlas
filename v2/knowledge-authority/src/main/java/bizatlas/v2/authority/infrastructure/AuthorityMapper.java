package bizatlas.v2.authority.infrastructure;

import java.util.List;

import bizatlas.v2.authority.application.MembershipRepository.AnswerDocument;
import bizatlas.v2.authority.application.MembershipRepository.GraphDetail;
import bizatlas.v2.authority.application.MembershipRepository.GraphEdge;
import bizatlas.v2.authority.application.MembershipRepository.HistoryOwner;
import bizatlas.v2.authority.application.MembershipRepository.IllustrationBinding;
import bizatlas.v2.authority.application.MembershipRepository.SearchDocument;
import bizatlas.v2.authority.application.MembershipRepository.SearchRow;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** MyBatis 仅使用复制的权威库结构，不在领域或接入层拼接 SQL。 */
@Mapper
interface AuthorityMapper {
    long snapshotEpoch();
    long currentEpoch();
    boolean mayRead(@Param("login") String login, @Param("space") String space);
    boolean mayReadBound(@Param("issuer") byte[] issuer, @Param("subject") byte[] subject, @Param("space") String space);
    HistoryOwner historyOwner(@Param("issuer") byte[] issuer, @Param("subject") byte[] subject, @Param("space") String space);
    boolean isMember(@Param("space") String space, @Param("channel") String channel, @Param("sequence") long sequence,
                     @Param("knowledgeId") String knowledgeId, @Param("version") long version);
    boolean isEdge(@Param("space") String space, @Param("channel") String channel, @Param("relation") ExactKnowledge relation,
                   @Param("source") ExactKnowledge source, @Param("target") ExactKnowledge target);
    GraphDetail describeEdge(@Param("space") String space, @Param("channel") String channel, @Param("relation") ExactKnowledge relation,
                             @Param("source") ExactKnowledge source, @Param("target") ExactKnowledge target);
    List<GraphEdge> graphRows(@Param("space") String space, @Param("channel") String channel, @Param("sequence") long sequence,
                             @Param("after") ExactKnowledge after, @Param("limit") int limit);
    IllustrationBinding referenceIllustration(@Param("space") String space, @Param("channel") String channel,
                                             @Param("ref") ExactKnowledge ref, @Param("asset") String assetId,
                                             @Param("reuse") String reuse);
    String calculationDefinition(@Param("space") String space, @Param("channel") String channel,
                                 @Param("ref") ExactKnowledge ref);
    SearchDocument searchDocument(@Param("space") String space, @Param("channel") String channel,
                                  @Param("ref") ExactKnowledge ref);
    List<AnswerDocument> answerDocuments(@Param("space") String space, @Param("channel") String channel,
                                         @Param("references") List<ExactKnowledge> references);
    boolean historySourcesAllowed(@Param("space") String space, @Param("channel") String channel, @Param("ref") ExactKnowledge ref);
    List<SearchRow> searchRows(@Param("space") String space, @Param("channel") String channel, @Param("sequence") long sequence,
                               @Param("after") String after, @Param("limit") int limit);
    boolean withdrawn(@Param("space") String space, @Param("channel") String channel, @Param("ref") ExactKnowledge ref);
    boolean hasRelease(@Param("space") String space, @Param("channel") String channel, @Param("sequence") long sequence);
    Long headSequence(@Param("space") String space, @Param("channel") String channel);
    List<ExactKnowledge> members(@Param("space") String space, @Param("channel") String channel, @Param("sequence") long sequence,
                                @Param("references") List<ExactKnowledge> references);
}
