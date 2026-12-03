package bizatlas.v2.graph;

import java.util.Map;

import bizatlas.contract.error.SystemException;
import bizatlas.v2.contracts.GovernanceDeadLetter;
import org.neo4j.driver.Session;
import tools.jackson.databind.ObjectMapper;

/** 图谱消费者保存稳定的坏消息定位，只有 Neo4j 确认事务后才允许推进位点。 */
final class GraphGovernanceFailures {
    private final Session session;
    private final ObjectMapper json;

    GraphGovernanceFailures(Session session, ObjectMapper json) {
        this.session = session;
        this.json = json;
        session.run("""
                CREATE CONSTRAINT governance_dead_letter_id IF NOT EXISTS
                FOR (failure:GovernanceDeadLetter) REQUIRE failure.id IS UNIQUE
                """).consume();
    }

    void save(GovernanceDeadLetter failure) {
        String body = json.writeValueAsString(failure);
        session.executeWrite(tx -> {
            var stored = tx.run("""
                    MERGE (failure:GovernanceDeadLetter {id: $id})
                    ON CREATE SET failure.details=$details, failure.consumerGroup=$consumerGroup,
                      failure.eventKey=$eventKey, failure.reason=$reason, failure.createdAt=datetime()
                    RETURN failure.details AS details
                    """, Map.of("id", failure.failureId(), "details", body, "consumerGroup", failure.group(),
                            "eventKey", failure.eventKey(), "reason", failure.reason())).single();
            if (!body.equals(stored.get("details").asString())) {
                throw new SystemException(GraphErrorCode.MQ_DEAD_LETTER_CONFLICT);
            }
            return null;
        });
    }
}
