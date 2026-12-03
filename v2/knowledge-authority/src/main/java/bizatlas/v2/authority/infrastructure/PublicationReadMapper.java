package bizatlas.v2.authority.infrastructure;

import java.util.List;

import bizatlas.v2.authority.application.PublicationReadStore;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 各查询沿发行清单及当前可读版本取数，探索空间和渠道由领域契约固定。 */
@Mapper
interface PublicationReadMapper {
    List<PublicationReadStore.Topic> topics(@Param("sequence") long sequence);
    String topic(@Param("sequence") long sequence, @Param("topic") String topic);
    List<PublicationReadStore.Card> cards(@Param("sequence") long sequence, @Param("refs") List<ExactKnowledge> references);
    List<PublicationReadStore.Card> flows(@Param("sequence") long sequence, @Param("topic") String topic);
    PublicationReadStore.DomainTerm domain(@Param("sequence") long sequence, @Param("code") String code);
    List<PublicationReadStore.DomainTopic> domainTopics(@Param("sequence") long sequence, @Param("code") String code);
    List<PublicationReadStore.Card> domainCards(@Param("sequence") long sequence, @Param("code") String code);
    PublicationReadStore.Entry entry(@Param("exact") ExactKnowledge exact);
    String flowPresentation(@Param("exact") ExactKnowledge exact);
    String flowPresentations(@Param("sequence") long sequence);
    List<PublicationReadStore.Relation> relations(@Param("exact") ExactKnowledge exact);
    List<PublicationReadStore.Version> versions(@Param("id") String knowledgeId);
    List<PublicationReadStore.ClaimSource> claimSources(@Param("exact") ExactKnowledge exact);
}
