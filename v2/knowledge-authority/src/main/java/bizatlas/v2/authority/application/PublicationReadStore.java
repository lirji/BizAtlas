package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.domain.ExactKnowledge;

/** 使用端仅从同一探索发行读取目录、正文与关系。 */
public interface PublicationReadStore {
    List<Topic> topics(long sequence);
    String topic(long sequence, String topic);
    List<Card> cards(long sequence, List<ExactKnowledge> references);
    List<Card> flows(long sequence, String topic);
    Entry entry(ExactKnowledge exact);
    String flowPresentation(ExactKnowledge exact);
    List<Relation> relations(ExactKnowledge exact);
    List<Version> versions(String knowledgeId);
    List<ClaimSource> claimSources(ExactKnowledge exact);

    record Card(String id, long version, String type, String title, String summary) {
        String key() { return id + "@" + version; }
    }
    record Topic(String key, String title, String scope) {}
    record Entry(String type, String title, String summary, String scope, String body) {}
    record Relation(String type, String reason, String conditions, String strength,
                    String id, long version, String title, boolean outgoing) {}
    record Version(long sequence, long version) {}
    record ClaimSource(String claimKey, String text, String level, String title, String url, String locator) {}
}
