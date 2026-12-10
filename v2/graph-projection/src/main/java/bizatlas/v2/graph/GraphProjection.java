package bizatlas.v2.graph;

import bizatlas.contract.error.SystemException;

import bizatlas.contract.error.ValidationException;

import bizatlas.contract.error.InfrastructureException;

import java.io.PrintStream;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Config;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.Value;
import org.springframework.boot.SpringApplication;
import tools.jackson.databind.ObjectMapper;

import bizatlas.v2.contracts.GovernanceBatchConsumer;

/** 用独立 Neo4j 保存可重建的版本关系，并在本地验证多跳关系中的准确编码。 */
public final class GraphProjection {
    private static final String UPSERT = """
            MERGE (g:ReferenceProjection {digest: $digest})
            SET g.sequence = $sequence, g.root = $root, g.maxDepth = $depth
            WITH g
            UNWIND $nodes AS item
            MERGE (v:ReferenceVersion {key: $digest + ':' + item.ref})
            SET v.ref = item.ref, v.title = item.title, v.digest = $digest
            WITH count(v) AS nodeCount
            UNWIND $edges AS item
            MATCH (a:ReferenceVersion {key: $digest + ':' + item.source})
            MATCH (b:ReferenceVersion {key: $digest + ':' + item.target})
            MERGE (a)-[r:REFERENCE_RELATION {key: $digest + ':' + item.ref}]->(b)
            SET r.ref = item.ref, r.type = item.type, r.conditionsJson = item.conditionsJson,
                r.reason = item.reason, r.strength = item.strength, r.declaredLevel = item.declaredLevel
            RETURN nodeCount, count(r) AS edgeCount
            """;
    private static final String PATHS = """
            MATCH (n:ReferenceVersion {key: $digest + ':' + $root})
            MATCH p=(n)-[rels:REFERENCE_RELATION*1..3]->(target:ReferenceVersion)
            WHERE length(p) <= $depth AND target.digest = $digest AND (target.ref = $target OR $target = '')
              AND none(v IN nodes(p) WHERE EXISTS {
                  MATCH (withdrawn:ReferenceWithdrawal)
                  WHERE withdrawn.key = $namespace + ':' + v.ref
              })
            RETURN target.ref AS targetRef, [v IN nodes(p) | v.ref] AS versions,
                   [r IN rels | r {.ref, .type, .conditionsJson, .reason, .strength, .declaredLevel}] AS edges
            ORDER BY length(p), target.ref, [r IN rels | r.ref]
            LIMIT 40
            """;

    private GraphProjection() {}

    /** 投影维护通过隔离命令完成，在线查询通过权威确认后交付路径。 */
    public static void main(String[] args) throws Exception {
        if (args.length == 1 && "serve".equals(args[0])) {
            SpringApplication.run(GraphRuntime.class);
            return;
        }
        if (args.length > 0 && "stage-release".equals(args[0])) {
            if (args.length != 3) throw new ValidationException(GraphErrorCode.STAGE_INPUT_INVALID);
            var json = new ObjectMapper();
            var staged = StagedReleaseTopology.stage(Path.of(args[1]), args[2], json);
            System.out.println(json.writeValueAsString(staged));
            return;
        }
        if (args.length < 1 || !switch (args[0]) {
            case "consume-withdrawal", "consume-publication" -> args.length <= 2;
            case "load", "status", "rebuild-release" -> args.length == 2;
            case "paths" -> args.length == 2 || args.length == 3;
            case "verified-path" -> args.length == 3;
            default -> false;
        }) {
            throw new IllegalArgumentException("参数为 load、status、paths、verified-path、rebuild-release、consume-publication 或 consume-withdrawal");
        }
        var json = new ObjectMapper();
        String namespace = GraphWithdrawal.namespace();
        try (var driver = newDriver();
             var session = driver.session(SessionConfig.forDatabase("neo4j"))) {
            if ("consume-withdrawal".equals(args[0])) {
                int polls = GovernanceBatchConsumer.limit(args);
                var output = System.out;
                output.println(json.writeValueAsString(Map.of("acknowledged",
                        new GraphWithdrawal(json, namespace).consume(session, polls, batchReceipts(json, output, polls)))));
                return;
            }
            if ("consume-publication".equals(args[0])) {
                try (var authority = new ProjectionAccess(json)) {
                    GraphGovernanceInbox.ensureConstraint(session);
                    var installed = new ArrayList<ReleaseTopology.Receipt>();
                    var feed = new GraphGovernanceFeed(json, namespace);
                    String token = System.getenv("BIZATLAS_V2_GRAPH_REBUILD_BEARER");
                    int polls = GovernanceBatchConsumer.limit(args);
                    var output = System.out;
                    int acknowledged = feed.consume(session, GraphGovernanceFeed.Operation.PUBLISHED, polls,
                            event -> installed.add(installPublication(session, namespace, event, authority, token, json)),
                            batchReceipts(json, output, polls));
                    output.println(json.writeValueAsString(Map.of("acknowledged", acknowledged, "releases", installed)));
                }
                return;
            }
            if ("rebuild-release".equals(args[0])) {
                try (var authority = new ProjectionAccess(json)) {
                    var release = ReleaseTopology.read(Long.parseLong(args[1]), authority,
                            System.getenv("BIZATLAS_V2_GRAPH_REBUILD_BEARER"), json);
                    System.out.println(json.writeValueAsString(ReleaseTopology.install(session, namespace, release)));
                }
                return;
            }
            var graph = ReferenceGraph.read(Path.of(args[1]), json);
            var result = switch (args[0]) {
                case "load" -> load(session, graph, json);
                case "status" -> GraphReconciliation.inspect(session, graph, namespace, json);
                case "verified-path" -> {
                    var choices = paths(session, graph, args[2], namespace);
                    if (choices.isEmpty()) {
                        yield response(graph, List.of());
                    }
                    try (var access = new ProjectionAccess(json)) {
                        yield response(graph, !access.canRead(graph, choices.getFirst(),
                                System.getenv("BIZATLAS_V2_AUTHORITY_TOKEN")) ? List.of() : List.of(choices.getFirst()));
                    }
                }
                default -> response(graph, paths(session, graph, args.length == 3 ? args[2] : "", namespace));
            };
            System.out.println(json.writeValueAsString(result));
        }
    }

    // CLI 保留单批的原总结，多轮模式才额外输出逐批 JSON。
    private static Consumer<GovernanceBatchConsumer.BatchReceipt> batchReceipts(ObjectMapper json, PrintStream output, int polls) {
        return receipt -> {
            if (polls > 1) {
                output.println(json.writeValueAsString(receipt));
            }
        };
    }

    static ReleaseTopology.Receipt installPublication(Session session, String namespace, GraphGovernanceFeed.Event event,
            ProjectionAccess authority, String token, ObjectMapper json) throws Exception {
        if (!authority.canReadRoot(event.originSequence(), event.reference(), token) && !authority.confirmedWithdrawal(event, token)) {
            throw new InfrastructureException(GraphErrorCode.PUBLICATION_NOT_CONFIRMED);
        }
        var topology = ReleaseTopology.read(event.originSequence(), authority, token, json);
        if (topology.epoch() < event.policyEpoch()) {
            throw new InfrastructureException(GraphErrorCode.PUBLICATION_POLICY_BEHIND);
        }
        var inbox = new GraphGovernanceInbox(namespace + ":" + event.eventId(), json.writeValueAsString(event));
        return ReleaseTopology.install(session, namespace, topology, inbox);
    }

    static Driver newDriver() {
        var endpoint = URI.create(System.getenv().getOrDefault("BIZATLAS_V2_NEO4J_URI", "bolt://127.0.0.1:17687"));
        if (!"bolt".equals(endpoint.getScheme()) || !"127.0.0.1".equals(endpoint.getHost()) || endpoint.getRawUserInfo() != null) {
            throw new ValidationException(GraphErrorCode.NEO4J_ENDPOINT_INVALID);
        }
        return newDriver(endpoint);
    }

    /** CLI 校验目标以后沿用同一凭据和连接预算。 */
    static Driver newDriver(URI endpoint) {
        var user = System.getenv().getOrDefault("BIZATLAS_V2_NEO4J_USER", "neo4j");
        var password = System.getenv("BIZATLAS_V2_NEO4J_PASSWORD");
        if (password == null || password.isBlank()) {
            throw new ValidationException(GraphErrorCode.NEO4J_CREDENTIALS_MISSING);
        }
        var config = Config.builder().withConnectionTimeout(3, TimeUnit.SECONDS)
                .withConnectionAcquisitionTimeout(5, TimeUnit.SECONDS)
                .withMaxTransactionRetryTime(3, TimeUnit.SECONDS).build();
        return GraphDatabase.driver(endpoint, AuthTokens.basic(user, password), config);
    }

    private static Map<String, Object> load(Session session, ReferenceGraph graph, ObjectMapper json) {
        session.run("CREATE CONSTRAINT reference_projection_digest IF NOT EXISTS FOR (g:ReferenceProjection) REQUIRE g.digest IS UNIQUE").consume();
        session.run("CREATE CONSTRAINT reference_version_key IF NOT EXISTS FOR (v:ReferenceVersion) REQUIRE v.key IS UNIQUE").consume();
        Map<String, Object> params = Map.of("digest", graph.graphSha256(), "sequence", graph.release().sequence(), "root", graph.root(),
                "depth", graph.maxDepth(), "nodes", graph.nodes().stream().map(node -> Map.of("ref", node.ref(), "title", node.title())).toList(),
                "edges", graph.edges().stream().map(edge -> edge.parameters(json)).toList());
        return session.executeWrite(tx -> {
            var counts = tx.run(UPSERT, params).single();
            if (counts.get("nodeCount").asInt() != graph.nodes().size() || counts.get("edgeCount").asInt() != graph.edges().size()) {
                throw new SystemException(GraphErrorCode.PROJECTION_COUNT_MISMATCH);
            }
            return Map.of("sequence", graph.release().sequence(), "graphSha256", graph.graphSha256(),
                    "nodes", counts.get("nodeCount").asInt(), "edges", counts.get("edgeCount").asInt());
        });
    }

    static List<ProjectedPath> paths(Session session, ReferenceGraph graph, String target, String namespace) {
        Map<String, Object> params = Map.of("digest", graph.graphSha256(), "root", graph.root(), "depth", graph.maxDepth(),
                "target", target, "namespace", namespace);
        return session.executeRead(tx -> tx.run(PATHS, params).list(record -> new ProjectedPath(
                record.get("targetRef").asString(), record.get("versions").asList(Value::asString),
                record.get("edges").asList(Value::asMap))));
    }

    private static Map<String, Object> response(ReferenceGraph graph, List<ProjectedPath> paths) {
        return Map.of("sequence", graph.release().sequence(), "graphSha256", graph.graphSha256(), "paths", paths);
    }

    record ProjectedPath(String targetRef, List<String> versions, List<Map<String, Object>> edges) {}
}
