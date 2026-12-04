package bizatlas.v2.authority.infrastructure;

import java.util.List;

import bizatlas.v2.authority.application.PublicationReadStore;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.springframework.stereotype.Repository;

/** 通过同一 MyBatis 数据源参加知识权威的策略快照，查询无本地或共享缓存。 */
@Repository
class MySqlPublicationRead implements PublicationReadStore {
    private final PublicationReadMapper mapper;

    MySqlPublicationRead(PublicationReadMapper mapper) {
        this.mapper = mapper;
    }

    public List<Topic> topics(long sequence) { return mapper.topics(sequence); }
    public String topic(String workspace, long sequence, String topic) { return mapper.topic(workspace, sequence, topic); }
    public String catalog(String workspace, long sequence) { return mapper.catalog(workspace, sequence); }
    public List<IndustryModule> industryModules(long sequence, String packPrefix) {
        return mapper.industryModules(sequence, packPrefix);
    }
    public List<ModuleDependency> moduleDependencies(String workspace, long sequence, List<ExactKnowledge> references) {
        return references.isEmpty() ? List.of() : mapper.moduleDependencies(workspace, sequence, references);
    }
    public List<Card> cards(String workspace, long sequence, List<ExactKnowledge> references, String channel) {
        return references.isEmpty() ? List.of() : mapper.cards(workspace, sequence, references, channel);
    }
    public List<Card> flows(long sequence, String topic) { return mapper.flows(sequence, topic); }
    public DomainTerm domain(long sequence, String code) { return mapper.domain(sequence, code); }
    public List<DomainTopic> domainTopics(long sequence, String code) { return mapper.domainTopics(sequence, code); }
    public List<Card> domainCards(long sequence, String code) { return mapper.domainCards(sequence, code); }
    public Long head(String channel) { return mapper.head(channel); }
    public Long currentVersion(long sequence, String id, String channel) { return mapper.currentVersion(sequence, id, channel); }
    public Entry entry(String workspace, ExactKnowledge exact, String channel) { return mapper.entry(workspace, exact, channel); }
    public String flowPresentation(ExactKnowledge exact, String channel) { return mapper.flowPresentation(exact, channel); }
    public String design(ExactKnowledge exact, String channel) { return mapper.design(exact, channel); }
    public List<Variation> variations(ExactKnowledge exact, String channel) { return mapper.variations(exact, channel); }
    public String flowPresentations(long sequence) { return mapper.flowPresentations(sequence); }
    public List<Relation> relations(ExactKnowledge exact, String channel) { return mapper.relations(exact, channel); }
    public List<Version> versions(String knowledgeId, String channel) { return mapper.versions(knowledgeId, channel); }
    public List<ClaimSource> claimSources(ExactKnowledge exact, String channel) { return mapper.claimSources(exact, channel); }
}
