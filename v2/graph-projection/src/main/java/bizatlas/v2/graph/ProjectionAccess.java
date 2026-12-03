package bizatlas.v2.graph;

import bizatlas.contract.error.ValidationException;

import bizatlas.contract.error.InfrastructureException;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 图谱引擎只召回候选。面向消费方返回路径前交由知识权威检查精确端点和关系。 */
final class ProjectionAccess implements AutoCloseable {
    private static final int MAX_RECEIPT_BYTES = 2 * 1024 * 1024;
    private final ObjectMapper json;
    private final URI origin;
    private final HttpClient client;

    ProjectionAccess(ObjectMapper json) {
        this.json = json;
        origin = URI.create(System.getenv().getOrDefault("BIZATLAS_V2_AUTHORITY_ORIGIN", "http://127.0.0.1:18814"));
        if (!"http".equals(origin.getScheme()) || !"127.0.0.1".equals(origin.getHost())
                || origin.getUserInfo() != null || origin.getQuery() != null || origin.getFragment() != null
                || !(origin.getPath().isEmpty() || "/".equals(origin.getPath()))) {
            throw new ValidationException(GraphErrorCode.AUTHORITY_ENDPOINT_INVALID);
        }
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    }

    /** 校验实际调用者对固定图谱根节点的访问，空候选也经过同一授权入口。 */
    boolean canReadRoot(ReferenceGraph graph, String token) throws IOException, InterruptedException {
        return canReadRoot(graph.release().sequence(), graph.root(), token);
    }

    boolean canReadRoot(long sequence, String reference, String token) throws IOException, InterruptedException {
        String[] exact = reference.split("@", 2);
        var endpoint = origin.resolve("/api/v2/knowledge/reference/releases/" + sequence
                + "/membership/" + exact[0] + "/" + exact[1]);
        var request = request(endpoint, token).GET().build();
        var receipt = authorized(request);
        if (receipt == null) {
            return false;
        }
        if (receipt.path("sequence").asLong() != sequence
                || !exact[0].equals(receipt.path("knowledgeId").asString(""))
                || Long.parseLong(exact[1]) != receipt.path("version").asLong()) {
            throw new InfrastructureException(GraphErrorCode.ROOT_RECEIPT_MISMATCH);
        }
        return true;
    }

    /** 只取权威候选拓扑，端点与路径文本均不从索引账户披露。 */
    JsonNode topology(long sequence, String after, long epoch, String token) throws IOException, InterruptedException {
        String query = after == null ? "" : "?policyEpoch=" + epoch + "&after=" + URLEncoder.encode(after, StandardCharsets.UTF_8);
        var endpoint = origin.resolve("/api/v2/knowledge/reference/releases/" + sequence + "/graph-edges" + query);
        return authorized(request(endpoint, token).GET().build());
    }

    /** 读取用户当前可见的精确路径详情。 */
    JsonNode describe(long sequence, ReleaseTopology.CandidatePath path, String token) throws IOException, InterruptedException {
        var endpoint = origin.resolve("/api/v2/knowledge/reference/releases/" + sequence + "/paths/describe");
        var body = Map.of("nodes", path.nodes(), "relations", path.edges());
        return authorized(request(endpoint, token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build());
    }

    /** 确认迟到发布所指精确版本已撤回，允许重建该发行仍有效的拓扑。 */
    boolean confirmedWithdrawal(GraphGovernanceFeed.Event event, String token) throws IOException, InterruptedException {
        var endpoint = origin.resolve("/api/v2/knowledge/reference/releases/" + event.originSequence()
                + "/withdrawals/" + event.knowledgeId() + "/" + event.version());
        var response = authorized(request(endpoint, token).GET().build());
        if (response == null) {
            return false;
        }
        var ref = response.path("reference");
        return ref.path("sequence").asLong() == event.originSequence() && ref.path("version").asLong() == event.version()
                && event.knowledgeId().equals(ref.path("knowledgeId").asString(""))
                && response.path("policyEpoch").asLong() >= event.policyEpoch();
    }

    /** 不读取缓存的允许决定。权威不可用时停止返回候选内容。 */
    boolean canRead(ReferenceGraph graph, GraphProjection.ProjectedPath path, String token) throws IOException, InterruptedException {
        var endpoint = origin.resolve("/api/v2/knowledge/reference/releases/" + graph.release().sequence() + "/paths/verify");
        var body = Map.of("nodes", path.versions(), "relations", path.edges().stream().map(edge -> edge.get("ref")).toList());
        var request = request(endpoint, token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();
        var receipt = authorized(request);
        if (receipt == null) {
            return false;
        }
        if (receipt.path("sequence").asInt() != graph.release().sequence()
                || receipt.path("hops").asInt() != path.edges().size()) {
            throw new InfrastructureException(GraphErrorCode.PATH_SCOPE_MISMATCH);
        }
        return true;
    }

    private HttpRequest.Builder request(URI endpoint, String token) {
        if (token == null || token.isBlank()) {
            throw new ValidationException(GraphErrorCode.ACCESS_TOKEN_REQUIRED);
        }
        return HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(4)).header("Authorization", "Bearer " + token);
    }

    private JsonNode authorized(HttpRequest request) throws IOException, InterruptedException {
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            if (response.statusCode() == 404) {
                return null;
            }
            if (response.statusCode() == 403) {
                throw new ScopeRejected();
            }
            if (response.statusCode() != 200) {
                throw new InfrastructureException(GraphErrorCode.AUTHORITY_HTTP_ERROR, GraphErrorCode.AUTHORITY_HTTP_ERROR.format(response.statusCode()), null);
            }
            byte[] bytes = body.readNBytes(MAX_RECEIPT_BYTES + 1);
            if (bytes.length > MAX_RECEIPT_BYTES) {
                throw new InfrastructureException(GraphErrorCode.AUTHORITY_RESPONSE_TOO_LARGE);
            }
            return json.readTree(bytes);
        }
    }

    @Override
    public void close() {
        client.close();
    }

    static final class ScopeRejected extends IOException {}
}
