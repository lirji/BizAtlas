package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.domain.ExactKnowledge;

/** 使用端仅从同一探索发行读取目录、正文与关系。 */
public interface PublicationReadStore {
    List<Topic> topics(long sequence);
    String topic(long sequence, String topic);
    List<Card> cards(long sequence, List<ExactKnowledge> references);
    List<Card> flows(long sequence, String topic);
    DomainTerm domain(long sequence, String code);
    List<DomainTopic> domainTopics(long sequence, String code);
    List<Card> domainCards(long sequence, String code);
    Entry entry(ExactKnowledge exact);
    String flowPresentation(ExactKnowledge exact);
    String flowPresentations(long sequence);
    List<Relation> relations(ExactKnowledge exact);
    List<Version> versions(String knowledgeId);
    List<ClaimSource> claimSources(ExactKnowledge exact);

    record Card(String id, long version, String type, String title, String summary) {
        String key() { return id + "@" + version; }
    }
    record Topic(String key, String title, String scope) {}
    record DomainTerm(String title, String definition) {}
    record DomainTopic(String key, String title, String groups) {}
    record Entry(String type, String title, String summary, String scope, String body) {}
    record Relation(String type, String reason, String conditions, String strength,
                    String id, long version, String title, boolean outgoing) {}
    record Version(long sequence, long version) {}
    record ClaimSource(String claimKey, String text, String level, String title, String url, String locator) {}
}
