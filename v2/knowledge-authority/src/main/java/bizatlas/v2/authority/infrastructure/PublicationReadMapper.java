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
    String topic(@Param("workspace") String workspace, @Param("sequence") long sequence, @Param("topic") String topic);
    String catalog(@Param("workspace") String workspace, @Param("sequence") long sequence);
    List<PublicationReadStore.IndustryModule> industryModules(@Param("sequence") long sequence,
                                                              @Param("packPrefix") String packPrefix);
    List<PublicationReadStore.ModuleDependency> moduleDependencies(@Param("workspace") String workspace, @Param("sequence") long sequence,
                                                                   @Param("refs") List<ExactKnowledge> references);
    List<PublicationReadStore.Card> cards(@Param("workspace") String workspace, @Param("sequence") long sequence,
                                         @Param("refs") List<ExactKnowledge> references, @Param("channel") String channel);
    List<PublicationReadStore.Card> flows(@Param("sequence") long sequence, @Param("topic") String topic);
    PublicationReadStore.DomainTerm domain(@Param("sequence") long sequence, @Param("code") String code);
    List<PublicationReadStore.DomainTopic> domainTopics(@Param("sequence") long sequence, @Param("code") String code);
    List<PublicationReadStore.Card> domainCards(@Param("sequence") long sequence, @Param("code") String code);
    Long head(@Param("channel") String channel);
    Long currentVersion(@Param("sequence") long sequence, @Param("id") String id, @Param("channel") String channel);
    PublicationReadStore.Entry entry(@Param("workspace") String workspace, @Param("exact") ExactKnowledge exact,
                                    @Param("channel") String channel);
    String flowPresentation(@Param("exact") ExactKnowledge exact, @Param("channel") String channel);
    String design(@Param("exact") ExactKnowledge exact, @Param("channel") String channel);
    List<PublicationReadStore.Variation> variations(@Param("exact") ExactKnowledge exact, @Param("channel") String channel);
    String flowPresentations(@Param("sequence") long sequence);
    List<PublicationReadStore.Relation> relations(@Param("exact") ExactKnowledge exact, @Param("channel") String channel);
    List<PublicationReadStore.Version> versions(@Param("id") String knowledgeId, @Param("channel") String channel);
    List<PublicationReadStore.ClaimSource> claimSources(@Param("exact") ExactKnowledge exact, @Param("channel") String channel);
}
