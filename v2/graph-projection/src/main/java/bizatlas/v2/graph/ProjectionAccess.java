package bizatlas.v2.graph;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;

/** 图谱引擎只召回候选。面向消费方返回路径前交由知识权威检查精确端点和关系。 */
final class ProjectionAccess {
    private final ObjectMapper json;
    private final URI origin;
    private final String token;

    ProjectionAccess(ObjectMapper json) {
        this.json = json;
        origin = URI.create(System.getenv().getOrDefault("BIZATLAS_V2_AUTHORITY_ORIGIN", "http://127.0.0.1:18814"));
        token = System.getenv("BIZATLAS_V2_AUTHORITY_TOKEN");
        if (!"http".equals(origin.getScheme()) || !"127.0.0.1".equals(origin.getHost())
                || origin.getUserInfo() != null || origin.getQuery() != null || origin.getFragment() != null
                || !(origin.getPath().isEmpty() || "/".equals(origin.getPath())) || token == null || token.isBlank()) {
            throw new IllegalArgumentException("需要回环知识权威入口与调用者令牌");
        }
    }

    /** 不读取缓存的允许决定。权威不可用时停止返回候选内容。 */
    boolean canRead(ReferenceGraph graph, GraphProjection.ProjectedPath path) throws IOException, InterruptedException {
        var endpoint = origin.resolve("/api/v2/knowledge/reference/releases/" + graph.release().sequence() + "/paths/verify");
        var body = Map.of("nodes", path.versions(), "relations", path.edges().stream().map(edge -> edge.get("ref")).toList());
        var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(5))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 404) {
                return false;
            }
            if (response.statusCode() != 200) {
                throw new IOException("知识权威未确认图谱路径");
            }
            var receipt = json.readTree(response.body());
            if (receipt.path("sequence").asInt() != graph.release().sequence()
                    || receipt.path("hops").asInt() != path.edges().size()) {
                throw new IOException("图谱路径回执的发行或关系数量不一致");
            }
            return true;
        }
    }
}
