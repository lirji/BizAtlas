package bizatlas.v2.graph;

import java.util.Map;
import java.util.function.Consumer;
import org.neo4j.driver.Session;
import tools.jackson.databind.ObjectMapper;

import bizatlas.v2.contracts.GovernanceBatchConsumer;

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
    int consume(Session session, int polls, Consumer<GovernanceBatchConsumer.BatchReceipt> confirmed) throws Exception {
        session.run("CREATE CONSTRAINT reference_withdrawal_key IF NOT EXISTS FOR (v:ReferenceWithdrawal) REQUIRE v.key IS UNIQUE").consume();
        GraphGovernanceInbox.ensureConstraint(session);
        return new GraphGovernanceFeed(json, namespace).consume(GraphGovernanceFeed.Operation.WITHDRAWN,
                polls, event -> apply(session, event), confirmed);
    }

    private void apply(Session session, GraphGovernanceFeed.Event event) {
        var inbox = new GraphGovernanceInbox(namespace + ":" + event.eventId(), json.writeValueAsString(event));
        Map<String, Object> parameters = Map.of("refKey", namespace + ":" + event.reference(),
                "eventId", event.eventId(), "epoch", event.policyEpoch());
        session.executeWrite(tx -> {
            inbox.claim(tx);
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
