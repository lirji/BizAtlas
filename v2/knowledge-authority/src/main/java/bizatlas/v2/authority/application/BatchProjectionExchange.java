package bizatlas.v2.authority.application;

import bizatlas.v2.authority.domain.IdentitySubject;
import bizatlas.v2.contracts.ExplorationBatchEvent;

/** 内部组件各自回读已登记的投影输入，并按物理消费事件分别签回。 */
public interface BatchProjectionExchange {
    Input input(IdentitySubject subject, String eventId, Component component);

    void confirm(IdentitySubject subject, String eventId, Component component, Confirmation confirmation);

    enum Component {
        SEARCH("search", "bizatlas-v2-search-projection"),
        GRAPH("graph", "bizatlas-v2-graph-projection"),
        CATALOG("catalog", "bizatlas-v2-catalog-projection"),
        MEDIA("media", "bizatlas-v2-resource-projection");

        private final String code;
        private final String client;

        Component(String code, String client) {
            this.code = code;
            this.client = client;
        }

        public String code() { return code; }
        public String client() { return client; }
    }

    record Input(ExplorationBatchEvent event, int count, String sha256, byte[] payload) {}
    record Confirmation(ExplorationBatchEvent event, String sha256, int count) {}

    /** 旧事件已被新预装、正式发行或撤回取代，消费者可安全确认该消息。 */
    final class Superseded extends RuntimeException {}
}
