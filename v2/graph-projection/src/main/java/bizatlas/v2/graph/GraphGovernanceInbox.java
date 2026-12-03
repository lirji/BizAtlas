package bizatlas.v2.graph;

import bizatlas.contract.error.ValidationException;

import java.util.Map;

import org.neo4j.driver.Session;
import org.neo4j.driver.TransactionContext;

/** 治理收件回执由图谱持久化，Broker 位点可以在回执提交后安全重试。 */
record GraphGovernanceInbox(String key, String body) {
    /** 兼容已有撤回回执，约束对一个命名空间内的发布和撤回共同生效。 */
    static void ensureConstraint(Session session) {
        session.run("CREATE CONSTRAINT reference_governance_inbox_key IF NOT EXISTS FOR (e:ReferenceGovernanceInbox) REQUIRE e.key IS UNIQUE").consume();
    }

    /** 同键并发在唯一键上串行。创建及完成回执和拓扑写入必须处于同一个事务。 */
    boolean claim(TransactionContext tx) {
        var row = tx.run("""
                MERGE (e:ReferenceGovernanceInbox {key: $key})
                ON CREATE SET e.body = $body
                RETURN e.body AS body, e.sequence IS NOT NULL AS completed
                """, Map.of("key", key, "body", body)).single();
        // 同一个事件键必须对应同一正文，否则不能沿用早先的完成回执。
        if (!body.equals(row.get("body").asString())) {
            throw new ValidationException(GraphErrorCode.MQ_EVENT_CONFLICT);
        }
        return !row.get("completed").asBoolean();
    }

    /** 固定本次实际安装或复用的代及计数，重放时回读原回执。 */
    void complete(TransactionContext tx, ReleaseTopology.Receipt result) {
        tx.run("""
                MATCH (e:ReferenceGovernanceInbox {key: $key})
                SET e.sequence = $sequence, e.epoch = $epoch, e.digest = $digest, e.nodes = $nodes, e.edges = $edges
                """, Map.of("key", key, "sequence", result.sequence(), "epoch", result.policyEpoch(),
                "digest", result.graphSha256(), "nodes", result.nodes(), "edges", result.edges())).consume();
    }

    /** 在撤回标记的同一事务中保存已处理的精确发行和事件修订。 */
    void completeWithdrawal(TransactionContext tx, GraphGovernanceFeed.Event event) {
        tx.run("""
                MATCH (e:ReferenceGovernanceInbox {key: $key})
                SET e.sequence = $sequence, e.epoch = $epoch
                """, Map.of("key", key, "sequence", event.originSequence(), "epoch", event.policyEpoch())).consume();
    }

}
