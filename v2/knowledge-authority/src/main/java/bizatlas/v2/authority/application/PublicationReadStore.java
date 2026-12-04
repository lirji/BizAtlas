package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.ReadingPurpose;

/** 使用端从用途确定的发行读取正文与关系，专题导航沿用探索发行。 */
public interface PublicationReadStore {
    List<Topic> topics(long sequence);
    default String topic(long sequence, String topic) { return topic(ExactKnowledge.WORKSPACE, sequence, topic); }
    String topic(String workspace, long sequence, String topic);
    default String catalog(long sequence) { return catalog(ExactKnowledge.WORKSPACE, sequence); }
    String catalog(String workspace, long sequence);
    List<IndustryModule> industryModules(long sequence, String packPrefix);
    /** 按选中模块的精确引用读取当前发行上下游，双端均须可读。 */
    default List<ModuleDependency> moduleDependencies(long sequence, List<ExactKnowledge> references) {
        return moduleDependencies(ExactKnowledge.WORKSPACE, sequence, references);
    }
    List<ModuleDependency> moduleDependencies(String workspace, long sequence, List<ExactKnowledge> references);
    default List<Card> cards(long sequence, List<ExactKnowledge> references) {
        return cards(sequence, references, ReadingPurpose.EXPLORATION.channel());
    }
    default List<Card> cards(long sequence, List<ExactKnowledge> references, String channel) {
        return cards(ExactKnowledge.WORKSPACE, sequence, references, channel);
    }
    List<Card> cards(String workspace, long sequence, List<ExactKnowledge> references, String channel);
    List<Card> flows(long sequence, String topic);
    DomainTerm domain(long sequence, String code);
    List<DomainTopic> domainTopics(long sequence, String code);
    List<Card> domainCards(long sequence, String code);
    Long head(String channel);
    Long currentVersion(long sequence, String id, String channel);
    default Entry entry(ExactKnowledge exact, String channel) { return entry(ExactKnowledge.WORKSPACE, exact, channel); }
    Entry entry(String workspace, ExactKnowledge exact, String channel);
    String flowPresentation(ExactKnowledge exact, String channel);
    String design(ExactKnowledge exact, String channel);
    List<Variation> variations(ExactKnowledge exact, String channel);
    String flowPresentations(long sequence);
    List<Relation> relations(ExactKnowledge exact, String channel);
    List<Version> versions(String knowledgeId, String channel);
    List<ClaimSource> claimSources(ExactKnowledge exact, String channel);

    record Card(String id, long version, String type, String title, String summary) {
        String key() { return id + "@" + version; }
    }
    record Topic(String key, String title, String scope) {}
    record IndustryModule(String topic, String topicTitle, String key, String title, String definition, String refs) {}
    record DomainTerm(String title, String definition) {}
    record DomainTopic(String key, String title, String groups) {}
    record Entry(String type, String title, String summary, String scope, String body, String lifecycle, String classification) {}
    record Variation(String id, Long version, String conditions, String inherit, String overrides) {}
    record Relation(String type, String reason, String conditions, String strength,
                    String id, long version, String title, boolean outgoing) {}
    record ModuleDependency(String id, long version, String sourceId, long sourceVersion, String sourceTitle,
                            String targetId, long targetVersion, String targetTitle, String reason,
                            String strength, String conditions) {}
    record Version(long sequence, long version) {}
    record ClaimSource(String claimKey, String text, String level, String title, String url, String locator) {}
}
