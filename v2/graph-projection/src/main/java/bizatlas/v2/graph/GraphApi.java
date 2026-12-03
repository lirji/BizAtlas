package bizatlas.v2.graph;

import bizatlas.contract.error.InfrastructureException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.neo4j.driver.Driver;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.exceptions.Neo4jException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 在线路径只披露同一快照中经权威核对的关系和端点。 */
@RestController
class GraphApi {
    static final String PATH = "/api/v2/graph/reference/releases/{sequence}/path";
    private final Driver driver;
    private final ProjectionAccess access;
    private final ReferenceGraph graph;
    private final ObjectMapper json;
    private final boolean governed;
    private final String namespace = GraphWithdrawal.namespace();
    private final Map<String, ReferenceGraph.Node> nodes;
    private final Map<String, ReferenceGraph.Edge> edges;

    GraphApi(Driver driver, ProjectionAccess access, ReferenceGraph graph, ObjectMapper json,
             @Value("${bizatlas.graph.governed-enabled}") boolean governed) {
        this.driver = driver;
        this.access = access;
        this.graph = graph;
        this.json = json;
        this.governed = governed;
        nodes = graph.nodes().stream().collect(Collectors.toUnmodifiableMap(ReferenceGraph.Node::ref, Function.identity()));
        edges = graph.edges().stream().collect(Collectors.toUnmodifiableMap(ReferenceGraph.Edge::ref, Function.identity()));
    }

    /** 权威服务失联时停止披露，旧图谱和来源摘要不会作为授权依据。 */
    @GetMapping(PATH)
    Receipt path(@AuthenticationPrincipal Jwt caller, @PathVariable long sequence,
                 @RequestParam String root, @RequestParam String target) throws IOException, InterruptedException {
        if (!ReferenceGraph.exact(root) || !ReferenceGraph.exact(target) || sequence < 1 || sequence > 0xffff_ffffL) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String token = caller.getTokenValue();
        if (governed && (sequence != graph.release().sequence() || !graph.root().equals(root))) {
            return governedPath(sequence, root, target, token);
        }
        if (!access.canReadRoot(graph, token) || sequence != graph.release().sequence() || !graph.root().equals(root)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        List<GraphProjection.ProjectedPath> choices;
        try (var session = driver.session(SessionConfig.forDatabase("neo4j"))) {
            choices = GraphProjection.paths(session, graph, target, namespace);
        }
        if (choices.isEmpty() || !access.canRead(graph, choices.getFirst(), token)) {
            return new Receipt(sequence, graph.graphSha256(), List.of());
        }
        return new Receipt(sequence, graph.graphSha256(), List.of(fromSnapshot(choices.getFirst())));
    }

    private Receipt governedPath(long sequence, String root, String target, String token) throws IOException, InterruptedException {
        if (!ReleaseTopology.precise(root) || !ReleaseTopology.precise(target)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (!access.canReadRoot(sequence, root, token)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        ReleaseTopology.Candidate snapshot;
        try (var session = driver.session(SessionConfig.forDatabase("neo4j"))) {
            snapshot = ReleaseTopology.candidates(session, sequence, root, target, namespace);
        }
        if (snapshot == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        for (var path : snapshot.paths()) {
            var receipt = access.describe(sequence, path, token);
            if (receipt != null) {
                return new Receipt(sequence, snapshot.digest(), List.of(fromAuthority(sequence, path, receipt)));
            }
        }
        return new Receipt(sequence, snapshot.digest(), List.of());
    }

    private Route fromAuthority(long sequence, ReleaseTopology.CandidatePath path, JsonNode proof) throws IOException {
        var details = proof.path("edges");
        if (proof.path("sequence").asLong() != sequence || !details.isArray() || details.size() != path.edges().size()) {
            throw new InfrastructureException(GraphErrorCode.PATH_RECEIPT_MISMATCH);
        }
        var routeNodes = new ArrayList<ReferenceGraph.Node>();
        var routeEdges = new ArrayList<ReferenceGraph.Edge>();
        for (int index = 0; index < details.size(); index++) {
            var row = details.get(index);
            String source = path.nodes().get(index);
            String target = path.nodes().get(index + 1);
            String ref = path.edges().get(index);
            if (!source.equals(row.path("source").asString("")) || !target.equals(row.path("target").asString(""))
                    || !ref.equals(row.path("ref").asString("")) || !row.path("sourceTitle").isTextual()
                    || !row.path("targetTitle").isTextual() || !row.path("type").isTextual()) {
                throw new InfrastructureException(GraphErrorCode.UNVERIFIED_PATH_ELEMENT);
            }
            if (index == 0) {
                routeNodes.add(new ReferenceGraph.Node(source, row.path("sourceTitle").asText()));
            }
            routeNodes.add(new ReferenceGraph.Node(target, row.path("targetTitle").asText()));
            String conditions = row.path("conditionsJson").asString(null);
            routeEdges.add(new ReferenceGraph.Edge(ref, source, target, row.path("type").asText(),
                    row.path("reason").asString(null), conditions == null ? null : json.readTree(conditions),
                    row.path("strength").asString(null), row.path("declaredLevel").asString(null)));
        }
        return new Route(List.copyOf(routeNodes), List.copyOf(routeEdges));
    }

    private Route fromSnapshot(GraphProjection.ProjectedPath path) throws IOException {
        var routeNodes = path.versions().stream().map(nodes::get).toList();
        if (routeNodes.contains(null) || path.edges().size() + 1 != routeNodes.size()) {
            throw new InfrastructureException(GraphErrorCode.NODE_SOURCE_MISMATCH);
        }
        var routeEdges = new ArrayList<ReferenceGraph.Edge>();
        for (int position = 0; position < path.edges().size(); position++) {
            var ref = path.edges().get(position).get("ref");
            var match = edges.get(ref);
            if (match == null || !match.source().equals(routeNodes.get(position).ref())
                    || !match.target().equals(routeNodes.get(position + 1).ref())) {
                throw new InfrastructureException(GraphErrorCode.EDGE_SOURCE_MISMATCH);
            }
            routeEdges.add(match);
        }
        return new Route(routeNodes, List.copyOf(routeEdges));
    }

    @ExceptionHandler(ProjectionAccess.ScopeRejected.class)
    ResponseEntity<Void> forbidden() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    }

    @ExceptionHandler({IOException.class, Neo4jException.class, InterruptedException.class, JacksonException.class})
    ResponseEntity<Void> unavailable(Exception error) {
        if (error instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }

    record Receipt(long sequence, String graphSha256, List<Route> paths) {}
    record Route(List<ReferenceGraph.Node> nodes, List<ReferenceGraph.Edge> edges) {}
}
