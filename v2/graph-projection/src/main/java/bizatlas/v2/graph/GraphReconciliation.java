package bizatlas.v2.graph;

import java.util.HashSet;
import java.util.Map;

import org.neo4j.driver.Session;
import tools.jackson.databind.ObjectMapper;

/** 在一次 Neo4j 读事务中比较登记快照、实际节点、关系与撤回记录。 */
final class GraphReconciliation {
    private static final int MAX_OBSERVED_ROWS = 751;

    private GraphReconciliation() {}

    /** 回执保留实际规模及匹配结果，便于发现总数相同的关系漂移。 */
    static Receipt inspect(Session session, ReferenceGraph graph, String namespace, ObjectMapper json) {
        var keys = Map.of("digest", graph.graphSha256(), "prefix", graph.graphSha256() + ":", "max", MAX_OBSERVED_ROWS,
                "namespace", namespace, "refs", graph.nodes().stream().map(ReferenceGraph.Node::ref).toList());
        return session.executeRead(tx -> {
            var marker = tx.run("""
                    MATCH (g:ReferenceProjection {digest:$digest})
                    RETURN g.sequence AS sequence,g.root AS root,g.maxDepth AS depth LIMIT 2
                    """, keys).list();
            var nodes = tx.run("""
                    MATCH (n:ReferenceVersion) WHERE n.key STARTS WITH $prefix
                    RETURN n.ref AS ref,n.title AS title,n.digest AS digest LIMIT $max
                    """, keys).list();
            var links = tx.run("""
                    MATCH (a:ReferenceVersion)-[r:REFERENCE_RELATION]->(b:ReferenceVersion)
                    WHERE a.key STARTS WITH $prefix
                    RETURN r.key AS key,b.digest AS targetDigest,
                        r {.ref,.type,.conditionsJson,.reason,.strength,.declaredLevel,source:a.ref,target:b.ref} AS detail
                    LIMIT $max
                    """, keys).list();
            var withdrawals = tx.run("""
                    UNWIND $refs AS ref
                    OPTIONAL MATCH (withdrawn:ReferenceWithdrawal {key:$namespace+':'+ref})
                    RETURN count(withdrawn) AS total,coalesce(max(withdrawn.epoch),0) AS latestEpoch
                    """, keys).single();
            int sequence = graph.release().sequence();
            boolean markerMatches = marker.size() == 1 && marker.getFirst().get("sequence").asInt(-1) == sequence
                    && graph.root().equals(marker.getFirst().get("root").asString(""))
                    && marker.getFirst().get("depth").asInt(-1) == graph.maxDepth();
            var actualNodes = nodes.stream().map(node -> new ReferenceGraph.Node(node.get("ref").asString(null),
                    node.get("title").asString(null))).toList();
            var actualLinks = links.stream().map(link -> link.get("detail").asMap()).toList();
            var expectedLinks = graph.edges().stream().map(edge -> edge.parameters(json)).toList();
            boolean nodesMatch = nodes.size() == graph.nodes().size() && new HashSet<>(actualNodes).equals(new HashSet<>(graph.nodes()))
                    && nodes.stream().allMatch(node -> graph.graphSha256().equals(node.get("digest").asString("")));
            boolean edgesMatch = links.size() == expectedLinks.size() && new HashSet<>(actualLinks).equals(new HashSet<>(expectedLinks))
                    && links.stream().allMatch(link -> (graph.graphSha256() + ":" + link.get("detail").get("ref").asString(""))
                        .equals(link.get("key").asString("")) && graph.graphSha256().equals(link.get("targetDigest").asString("")));
            return new Receipt(sequence, graph.graphSha256(), nodes.size(), links.size(), markerMatches, nodesMatch, edgesMatch,
                    withdrawals.get("total").asInt(), withdrawals.get("latestEpoch").asLong());
        });
    }

    record Receipt(int sequence, String graphSha256, int nodes, int edges, boolean markerMatches, boolean nodesMatch,
                   boolean edgesMatch, int withdrawnNodes, long latestObservedWithdrawalEpoch) {}
}
