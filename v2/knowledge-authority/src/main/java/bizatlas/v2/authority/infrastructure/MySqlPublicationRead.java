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
    public String topic(long sequence, String topic) { return mapper.topic(sequence, topic); }
    public List<Card> cards(long sequence, List<ExactKnowledge> references) {
        return references.isEmpty() ? List.of() : mapper.cards(sequence, references);
    }
    public List<Card> flows(long sequence, String topic) { return mapper.flows(sequence, topic); }
    public DomainTerm domain(long sequence, String code) { return mapper.domain(sequence, code); }
    public List<DomainTopic> domainTopics(long sequence, String code) { return mapper.domainTopics(sequence, code); }
    public List<Card> domainCards(long sequence, String code) { return mapper.domainCards(sequence, code); }
    public Entry entry(ExactKnowledge exact) { return mapper.entry(exact); }
    public String flowPresentation(ExactKnowledge exact) { return mapper.flowPresentation(exact); }
    public String flowPresentations(long sequence) { return mapper.flowPresentations(sequence); }
    public List<Relation> relations(ExactKnowledge exact) { return mapper.relations(exact); }
    public List<Version> versions(String knowledgeId) { return mapper.versions(knowledgeId); }
    public List<ClaimSource> claimSources(ExactKnowledge exact) { return mapper.claimSources(exact); }
}
