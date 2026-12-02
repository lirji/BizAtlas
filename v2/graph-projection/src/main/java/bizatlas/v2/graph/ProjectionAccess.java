package bizatlas.v2.graph;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 图谱引擎只召回候选。面向消费方返回路径前交由知识权威检查精确端点和关系。 */
final class ProjectionAccess implements AutoCloseable {
    private final ObjectMapper json;
    private final URI origin;
    private final HttpClient client;

    ProjectionAccess(ObjectMapper json) {
        this.json = json;
        origin = URI.create(System.getenv().getOrDefault("BIZATLAS_V2_AUTHORITY_ORIGIN", "http://127.0.0.1:18814"));
        if (!"http".equals(origin.getScheme()) || !"127.0.0.1".equals(origin.getHost())
                || origin.getUserInfo() != null || origin.getQuery() != null || origin.getFragment() != null
                || !(origin.getPath().isEmpty() || "/".equals(origin.getPath()))) {
            throw new IllegalArgumentException("需要回环知识权威入口");
        }
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    }

    /** 校验实际调用者对固定图谱根节点的访问，空候选也经过同一授权入口。 */
    boolean canReadRoot(ReferenceGraph graph, String token) throws IOException, InterruptedException {
        String[] exact = graph.root().split("@", 2);
        var endpoint = origin.resolve("/api/v2/knowledge/reference/releases/" + graph.release().sequence()
                + "/membership/" + exact[0] + "/" + exact[1]);
        var request = request(endpoint, token).GET().build();
        var receipt = authorized(request);
        if (receipt == null) {
            return false;
        }
        if (receipt.path("sequence").asInt() != graph.release().sequence()
                || !exact[0].equals(receipt.path("knowledgeId").asString(""))
                || Long.parseLong(exact[1]) != receipt.path("version").asLong()) {
            throw new IOException("图谱根节点与权威回执不一致");
        }
        return true;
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
            throw new IOException("图谱路径回执的发行或关系数量不一致");
        }
        return true;
    }

    private HttpRequest.Builder request(URI endpoint, String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("需要调用者令牌");
        }
        return HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(4)).header("Authorization", "Bearer " + token);
    }

    private JsonNode authorized(HttpRequest request) throws IOException, InterruptedException {
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 404) {
            return null;
        }
        if (response.statusCode() == 403) {
            throw new ScopeRejected();
        }
        if (response.statusCode() != 200) {
            throw new IOException("知识权威未确认图谱范围");
        }
        return json.readTree(response.body());
    }

    @Override
    public void close() {
        client.close();
    }

    static final class ScopeRejected extends IOException {}
}
