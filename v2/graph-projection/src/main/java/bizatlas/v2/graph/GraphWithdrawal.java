package bizatlas.v2.graph;

import java.util.Map;
import org.neo4j.driver.Session;
import tools.jackson.databind.ObjectMapper;

/** 按精确版本给已撤回节点加失效标记，保留已入库投影和旧发行历史。 */
final class GraphWithdrawal {
    private final ObjectMapper json;
    private final String namespace;

    GraphWithdrawal(ObjectMapper json, String namespace) {
        this.json = json;
        this.namespace = namespace;
    }

    static String namespace() {
        String configured = System.getenv().getOrDefault("BIZATLAS_V2_GRAPH_PROJECTION_NAMESPACE", "reference");
        if (!configured.matches("[a-z][a-z0-9-]{0,31}")) {
            throw new IllegalArgumentException("图谱治理投影命名空间无效");
        }
        return configured;
    }

    /** Neo4j 提交回执及失效标记后才提交 MQ 消费位点。 */
    int consume(Session session) throws Exception {
        session.run("CREATE CONSTRAINT reference_withdrawal_key IF NOT EXISTS FOR (v:ReferenceWithdrawal) REQUIRE v.key IS UNIQUE").consume();
        session.run("CREATE CONSTRAINT reference_governance_inbox_key IF NOT EXISTS FOR (e:ReferenceGovernanceInbox) REQUIRE e.key IS UNIQUE").consume();
        return new GraphGovernanceFeed(json, namespace).consume(GraphGovernanceFeed.Operation.WITHDRAWN, event -> apply(session, event));
    }

    private void apply(Session session, GraphGovernanceFeed.Event event) {
        String body = json.writeValueAsString(event);
        Map<String, Object> parameters = Map.of("messageKey", namespace + ":" + event.eventId(), "body", body,
                "refKey", namespace + ":" + event.reference(),
                "eventId", event.eventId(), "epoch", event.policyEpoch());
        session.executeWrite(tx -> {
            String previous = tx.run("""
                    MERGE (e:ReferenceGovernanceInbox {key: $messageKey})
                    ON CREATE SET e.body = $body
                    RETURN e.body AS body
                    """, parameters).single().get("body").asString();
            if (!body.equals(previous)) {
                throw new IllegalArgumentException("图谱收到同事件编号的不同撤回内容");
            }
            tx.run("""
                    MERGE (v:ReferenceWithdrawal {key: $refKey})
                    ON CREATE SET v.epoch = 0
                    FOREACH (unused IN CASE WHEN v.epoch < $epoch THEN [1] ELSE [] END |
                        SET v.epoch = $epoch, v.eventId = $eventId
                    )
                    """, parameters).consume();
            return null;
        });
    }

}
