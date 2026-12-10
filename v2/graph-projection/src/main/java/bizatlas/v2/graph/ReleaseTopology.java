package bizatlas.v2.graph;

import bizatlas.contract.error.SystemException;

import bizatlas.contract.error.ValidationException;

import bizatlas.contract.error.InfrastructureException;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.neo4j.driver.Session;
import org.neo4j.driver.TransactionConfig;
import org.neo4j.driver.Value;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

/** 发行拓扑只保存精确引用，任何用户可见的标题、条件和理由均由权威当次确认。 */
final class ReleaseTopology {
    private static final int PAGE_SIZE = 100;
    static final int MAX_EDGES = 25_000;
    static final long MAX_SEQUENCE = 0xffff_ffffL;
    private static final Pattern REFERENCE = Pattern.compile("[a-z][a-z0-9-]*(?:\\.[a-z][a-z0-9-]*)+@([1-9][0-9]{0,9})");
    private static final TransactionConfig WRITE_LIMIT = TransactionConfig.builder().withTimeout(Duration.ofSeconds(25)).build();
    private static final String CANDIDATES = """
            MATCH (m:GovernedReferenceRelease {key:$scope})
            WHERE m.generation IS NOT NULL
            CALL (m) {
              MATCH (a:GovernedReferenceNode {key:m.generation + ':' + $root})
              MATCH (b:GovernedReferenceNode {key:m.generation + ':' + $target})
              MATCH p=(a)-[rs:GOVERNED_REFERENCE_RELATION*1..3]->(b)
              WHERE none(v IN nodes(p) WHERE EXISTS {
                MATCH (w:ReferenceWithdrawal {key: $namespace + ':' + v.ref})
              })
                AND all(v IN nodes(p) WHERE single(other IN nodes(p) WHERE other = v))
              WITH p,rs ORDER BY length(p), [r IN rs | r.ref] LIMIT 5
              RETURN collect({nodes:[v IN nodes(p) | v.ref], edges:[r IN rs | r.ref]}) AS paths
            }
            RETURN m.digest AS digest, paths
            """;

    private ReleaseTopology() {}

    static boolean precise(String reference) {
        if (reference == null || reference.length() > 202) {
            return false;
        }
        var match = REFERENCE.matcher(reference);
        return match.matches() && Long.parseLong(match.group(1)) <= MAX_SEQUENCE;
    }

    /** 固定策略修订读取完整发行拓扑，超过预算及重复见证均不得接替当前代。 */
    static Publication read(long sequence, ProjectionAccess authority, String token, ObjectMapper json) throws Exception {
        if (sequence < 1 || sequence > MAX_SEQUENCE) {
            throw new ValidationException(GraphErrorCode.INVALID_RELEASE);
        }
        var nodes = new LinkedHashSet<String>();
        var seen = new LinkedHashSet<String>();
        var edges = new ArrayList<Map<String, String>>();
        long epoch = 0;
        String after = null;
        while (true) {
            var page = authority.topology(sequence, after, epoch, token);
            if (page == null || page.path("sequence").asLong() != sequence || page.path("policyEpoch").asLong() < 1
                    || epoch > 0 && page.path("policyEpoch").asLong() != epoch) {
                throw new InfrastructureException(GraphErrorCode.TOPOLOGY_POLICY_UNCONFIRMED);
            }
            epoch = page.path("policyEpoch").asLong();
            var rows = page.path("edges");
            if (!rows.isArray() || rows.size() > PAGE_SIZE || edges.size() + rows.size() > MAX_EDGES) {
                throw new InfrastructureException(GraphErrorCode.TOPOLOGY_BUDGET_EXCEEDED);
            }
            if (rows.isEmpty()) {
                break;
            }
            for (var row : rows) {
                String ref = row.path("ref").asString("");
                String from = row.path("source").asString("");
                String to = row.path("target").asString("");
                if (!precise(ref) || !precise(from) || !precise(to) || from.equals(to) || !seen.add(ref)) {
                    throw new InfrastructureException(GraphErrorCode.TOPOLOGY_REFERENCE_INVALID);
                }
                nodes.add(from);
                nodes.add(to);
                edges.add(Map.of("ref", ref, "source", from, "target", to));
                after = ref;
            }
        }
        return new Publication(sequence, epoch, digest(edges, json), List.copyOf(nodes), List.copyOf(edges));
    }

    /** 统一分页重建和离线批次输入的关系顺序、字段序列化及摘要。 */
    static String digest(List<Map<String, String>> edges, ObjectMapper json) {
        var canonical = json.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).writeValueAsBytes(edges);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new SystemException(GraphErrorCode.TOPOLOGY_DIGEST_UNAVAILABLE,
                    GraphErrorCode.TOPOLOGY_DIGEST_UNAVAILABLE.message(), unavailable);
        }
    }

    /** 在同一事务安装新代并推进策略水位，旧代仍可供演练账号核对。 */
    static Receipt install(Session session, String namespace, Publication graph) {
        return install(session, namespace, graph, null);
    }

    /** 收到治理发布时将原始消费回执与图谱代一并提交。 */
    static Receipt install(Session session, String namespace, Publication graph, GraphGovernanceInbox inbox) {
        return install(session, namespace, graph, inbox, false);
    }

    /** 批次重投允许在同一策略和摘要上重新补齐实际丢失的关系。 */
    static Receipt installBatch(Session session, String namespace, Publication graph) {
        return install(session, namespace, graph, null, true);
    }

    private static Receipt install(Session session, String namespace, Publication graph, GraphGovernanceInbox inbox,
                                   boolean reconstruct) {
        ensureReleaseConstraint(session);
        session.run("CREATE CONSTRAINT governed_reference_node_key IF NOT EXISTS FOR (n:GovernedReferenceNode) REQUIRE n.key IS UNIQUE").consume();
        String scope = namespace + ":" + graph.sequence();
        String generation = scope + ":" + graph.digest();
        var values = Map.<String, Object>of("scope", scope, "generation", generation, "digest", graph.digest(),
                "epoch", graph.epoch(), "nodes", graph.nodes(), "edges", graph.edges());
        return session.executeWrite(tx -> {
            // 回放仍按当前策略对齐图谱，首次提交后的原始回执保持可查。
            boolean recordReceipt = inbox != null && inbox.claim(tx);
            var prior = tx.run("""
                    MERGE (m:GovernedReferenceRelease {key:$scope}) ON CREATE SET m.epoch=0
                    SET m.epoch=m.epoch
                    RETURN m.epoch AS epoch,m.digest AS digest,m.nodeCount AS nodes,m.edgeCount AS edges,
                           coalesce(m.withdrawn,false) AS withdrawn
                    """, values).single();
            // 迟到事件可结束消费，但不能让已安装发行切回更早的策略修订。
            if (prior.get("withdrawn").asBoolean()) {
                throw new SystemException(GraphErrorCode.TOPOLOGY_POLICY_CONFLICT);
            }
            long previousEpoch = prior.get("epoch").asLong();
            if (previousEpoch == graph.epoch() && !graph.digest().equals(prior.get("digest").asString())) {
                throw new SystemException(GraphErrorCode.TOPOLOGY_POLICY_CONFLICT);
            }
            if (previousEpoch > graph.epoch() || previousEpoch == graph.epoch() && !reconstruct) {
                var result = new Receipt(graph.sequence(), previousEpoch, prior.get("digest").asString(),
                        prior.get("nodes").asInt(), prior.get("edges").asInt());
                if (recordReceipt) {
                    inbox.complete(tx, result);
                }
                return result;
            }
            int nodes = tx.run("""
                    UNWIND $nodes AS ref
                    MERGE (n:GovernedReferenceNode {key:$generation + ':' + ref})
                    ON CREATE SET n.ref=ref
                    RETURN count(n) AS nodes
                    """, values).single().get("nodes").asInt();
            int edges = tx.run("""
                    UNWIND $edges AS row
                    MATCH (a:GovernedReferenceNode {key:$generation + ':' + row.source})
                    MATCH (b:GovernedReferenceNode {key:$generation + ':' + row.target})
                    MERGE (a)-[r:GOVERNED_REFERENCE_RELATION {ref:row.ref}]->(b)
                    RETURN count(r) AS edges
                    """, values).single().get("edges").asInt();
            // 缺失端点会让 Cypher 跳过该边。计数回执符合清单后才允许切换当前拓扑代。
            if (nodes != graph.nodes().size() || edges != graph.edges().size()) {
                throw new SystemException(GraphErrorCode.TOPOLOGY_COUNT_MISMATCH);
            }
            tx.run("""
                    MATCH (m:GovernedReferenceRelease {key:$scope})
                    SET m.epoch=$epoch,m.generation=$generation,m.digest=$digest,m.nodeCount=$nodes,m.edgeCount=$edges
                    """, Map.of("scope", scope, "generation", generation, "digest", graph.digest(), "epoch", graph.epoch(),
                    "nodes", nodes, "edges", edges)).consume();
            var result = new Receipt(graph.sequence(), graph.epoch(), graph.digest(), nodes, edges);
            if (recordReceipt) {
                inbox.complete(tx, result);
            }
            return result;
        }, WRITE_LIMIT);
    }

    /** 重放也逐条读 Neo4j 实际关系，避免已经丢失端点的本地投影仅凭旧元数据通过回执。 */
    static void verifyBatch(Session session, String namespace, Publication graph) throws InfrastructureException {
        var values = Map.<String, Object>of("scope", namespace + ":" + graph.sequence(), "digest", graph.digest(),
                "nodeLimit", graph.nodes().size() + 1, "edgeLimit", graph.edges().size() + 1);
        var result = session.executeRead(tx -> tx.run("""
                MATCH (m:GovernedReferenceRelease {key:$scope,digest:$digest})
                WHERE m.generation IS NOT NULL AND NOT coalesce(m.withdrawn,false)
                CALL (m) {
                  MATCH (n:GovernedReferenceNode) WHERE n.key STARTS WITH m.generation + ':'
                  WITH n LIMIT $nodeLimit
                  RETURN collect(n.ref) AS nodes
                }
                CALL (m) {
                  MATCH (a:GovernedReferenceNode)-[r:GOVERNED_REFERENCE_RELATION]->(b:GovernedReferenceNode)
                  WHERE a.key STARTS WITH m.generation + ':' AND b.key STARTS WITH m.generation + ':'
                  WITH a,r,b LIMIT $edgeLimit
                  RETURN collect({ref:r.ref,source:a.ref,target:b.ref}) AS edges
                }
                RETURN m.epoch AS epoch,nodes,edges
                """, values).list(row -> new ReadBack(row.get("epoch").asLong(), row.get("nodes").asList(Value::asString),
                row.get("edges").asList(edge -> edge.asMap(Value::asString))))).stream().findFirst().orElse(null);
        if (result == null || result.epoch() < graph.epoch() || result.nodes().size() != graph.nodes().size()
                || result.edges().size() != graph.edges().size() || !new HashSet<>(result.nodes()).equals(new HashSet<>(graph.nodes()))
                || !new HashSet<>(result.edges()).equals(new HashSet<>(graph.edges()))) {
            throw new InfrastructureException(GraphErrorCode.STAGE_RECEIPT_MISMATCH);
        }
    }

    /** 只撤销该候选发行的拓扑指针。保留墓碑阻止迟到的暂存或重建重新使该代可见。 */
    static void withdrawBatch(Session session, String namespace, long sequence, long epoch) throws InfrastructureException {
        ensureReleaseConstraint(session);
        boolean withdrawn = session.executeWrite(tx -> tx.run("""
                MERGE (m:GovernedReferenceRelease {key:$scope}) ON CREATE SET m.epoch=0
                SET m.epoch=CASE WHEN m.epoch > $epoch THEN m.epoch ELSE $epoch END,m.withdrawn=true
                REMOVE m.generation
                RETURN m.withdrawn AND m.generation IS NULL AND m.epoch >= $epoch AS retired
                """, Map.of("scope", namespace + ":" + sequence, "epoch", epoch)).single().get("retired").asBoolean(), WRITE_LIMIT);
        if (!withdrawn) throw new InfrastructureException(GraphErrorCode.WITHDRAWAL_NOT_CONFIRMED);
    }

    private static void ensureReleaseConstraint(Session session) {
        session.run("CREATE CONSTRAINT governed_reference_release_key IF NOT EXISTS FOR (m:GovernedReferenceRelease) REQUIRE m.key IS UNIQUE")
                .consume();
    }

    /** 关系候选仅从已完整安装的一个发行代读取。 */
    static Candidate candidates(Session session, long sequence, String root, String target, String namespace) {
        var values = Map.<String, Object>of("scope", namespace + ":" + sequence, "namespace", namespace, "root", root, "target", target);
        return session.executeRead(tx -> tx.run(CANDIDATES, values).list(row -> new Candidate(row.get("digest").asString(),
                row.get("paths").asList(path -> new CandidatePath(path.get("nodes").asList(Value::asString),
                        path.get("edges").asList(Value::asString))))).stream().findFirst().orElse(null));
    }

    record Publication(long sequence, long epoch, String digest, List<String> nodes, List<Map<String, String>> edges) {}
    record Receipt(long sequence, long policyEpoch, String graphSha256, int nodes, int edges) {}
    private record ReadBack(long epoch, List<String> nodes, List<Map<String, String>> edges) {}
    record Candidate(String digest, List<CandidatePath> paths) {}
    record CandidatePath(List<String> nodes, List<String> edges) {}
}
