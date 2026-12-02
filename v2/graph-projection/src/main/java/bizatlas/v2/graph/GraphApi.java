package bizatlas.v2.graph;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.neo4j.driver.Driver;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.exceptions.Neo4jException;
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

/** 在线路径只披露同一快照中经权威核对的关系和端点。 */
@RestController
class GraphApi {
    static final String PATH = "/api/v2/graph/reference/releases/{sequence}/path";
    private final Driver driver;
    private final ProjectionAccess access;
    private final ReferenceGraph graph;
    private final String namespace = GraphWithdrawal.namespace();
    private final Map<String, ReferenceGraph.Node> nodes;
    private final Map<String, ReferenceGraph.Edge> edges;

    GraphApi(Driver driver, ProjectionAccess access, ReferenceGraph graph) {
        this.driver = driver;
        this.access = access;
        this.graph = graph;
        nodes = graph.nodes().stream().collect(Collectors.toUnmodifiableMap(ReferenceGraph.Node::ref, Function.identity()));
        edges = graph.edges().stream().collect(Collectors.toUnmodifiableMap(ReferenceGraph.Edge::ref, Function.identity()));
    }

    /** 权威服务失联时停止披露，旧图谱和来源摘要不会作为授权依据。 */
    @GetMapping(PATH)
    Receipt path(@AuthenticationPrincipal Jwt caller, @PathVariable int sequence,
                 @RequestParam String root, @RequestParam String target) throws IOException, InterruptedException {
        if (!ReferenceGraph.exact(root) || !ReferenceGraph.exact(target) || sequence < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String token = caller.getTokenValue();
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

    private Route fromSnapshot(GraphProjection.ProjectedPath path) throws IOException {
        var routeNodes = path.versions().stream().map(nodes::get).toList();
        if (routeNodes.contains(null) || path.edges().size() + 1 != routeNodes.size()) {
            throw new IOException("图谱端点与登记来源不一致");
        }
        var routeEdges = new ArrayList<ReferenceGraph.Edge>();
        for (int position = 0; position < path.edges().size(); position++) {
            var ref = path.edges().get(position).get("ref");
            var match = edges.get(ref);
            if (match == null || !match.source().equals(routeNodes.get(position).ref())
                    || !match.target().equals(routeNodes.get(position + 1).ref())) {
                throw new IOException("图谱关系与登记来源不一致");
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

    record Receipt(int sequence, String graphSha256, List<Route> paths) {}
    record Route(List<ReferenceGraph.Node> nodes, List<ReferenceGraph.Edge> edges) {}
}
