package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.domain.ExactKnowledge;

/** 在已经授权的发行快照内读设计目录、词表和菜单编排。 */
public interface DesignReferenceStore {
    Snapshot release(String channel, Long sequence);
    long total(long manifest, boolean formal, ReadDesignReference.Filter filter);
    List<Card> browse(long manifest, boolean formal, ReadDesignReference.Filter filter, int limit);
    List<Domain> domains(long taxonomy);
    List<ModuleRow> modules(long manifest, boolean formal, String selected);
    List<MenuRow> menus(long manifest, boolean formal, String module);
    List<Card> references(long manifest, boolean formal, List<ExactKnowledge> exact);

    record Snapshot(long manifest, long sequence, long taxonomy) {}
    record Card(String id, long version, String title, String summary) {
        String exactKey() { return id + "@" + version; }
    }
    record Domain(String code, String title) {}
    record ModuleRow(String topic, String topicTitle, String key, String title, String refs) {}
    record MenuRow(String terminal, String role, String entries) {}
}
