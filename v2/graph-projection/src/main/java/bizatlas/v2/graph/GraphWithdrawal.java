package bizatlas.v2.graph;

import bizatlas.contract.error.ValidationException;

import bizatlas.contract.error.InfrastructureException;

import java.util.Map;
import java.util.function.Consumer;
import org.neo4j.driver.Session;
import tools.jackson.databind.ObjectMapper;

import bizatlas.v2.contracts.GovernanceAccessToken;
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
            throw new ValidationException(GraphErrorCode.NAMESPACE_INVALID);
        }
        return configured;
    }

    /** Neo4j 提交回执及失效标记后才提交 MQ 消费位点。 */
    int consume(Session session, int polls, Consumer<GovernanceBatchConsumer.BatchReceipt> confirmed) throws Exception {
        String token = System.getenv("BIZATLAS_V2_GRAPH_REBUILD_BEARER");
        try (var authority = new ProjectionAccess(json)) {
            return new GraphGovernanceFeed(json, namespace).consume(session, GraphGovernanceFeed.Operation.WITHDRAWN,
                    polls, handler(session, authority, () -> token), confirmed);
        }
    }

    /** 确认权威撤回事实后才提交 Neo4j 失效标记，临时依赖失败保留待处理位置。 */
    GraphGovernanceFeed.Handler handler(Session session, ProjectionAccess authority, GovernanceAccessToken.Source identity) {
        session.run("CREATE CONSTRAINT reference_withdrawal_key IF NOT EXISTS FOR (v:ReferenceWithdrawal) REQUIRE v.key IS UNIQUE").consume();
        GraphGovernanceInbox.ensureConstraint(session);
        return event -> {
            if (!authority.confirmedWithdrawal(event, identity.bearer())) {
                throw new InfrastructureException(GraphErrorCode.WITHDRAWAL_NOT_CONFIRMED);
            }
            apply(session, event);
        };
    }

    private void apply(Session session, GraphGovernanceFeed.Event event) {
        var inbox = new GraphGovernanceInbox(namespace + ":" + event.eventId(), json.writeValueAsString(event));
        Map<String, Object> parameters = Map.of("refKey", namespace + ":" + event.reference(),
                "eventId", event.eventId(), "epoch", event.policyEpoch());
        session.executeWrite(tx -> {
            if (!inbox.claim(tx)) {
                return null;
            }
            tx.run("""
                    MERGE (v:ReferenceWithdrawal {key: $refKey})
                    ON CREATE SET v.epoch = 0
                    FOREACH (unused IN CASE WHEN v.epoch < $epoch THEN [1] ELSE [] END |
                        SET v.epoch = $epoch, v.eventId = $eventId
                    )
                    """, parameters).consume();
            inbox.completeWithdrawal(tx, event);
            return null;
        });
    }

}
