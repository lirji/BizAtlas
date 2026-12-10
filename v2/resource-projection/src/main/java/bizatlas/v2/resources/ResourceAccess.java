package bizatlas.v2.resources;

import bizatlas.contract.error.ValidationException;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.v2.contracts.ExplorationBatchProjection;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import tools.jackson.databind.ObjectMapper;

/** 每次下载将原调用者送至知识权威检查绑定、版本和研究使用范围。 */
final class ResourceAccess implements AutoCloseable {
    private final URI origin;
    private final HttpClient http;
    private final ObjectMapper json;

    ResourceAccess(URI origin, ObjectMapper json) {
        if (!"http".equals(origin.getScheme()) || !"127.0.0.1".equals(origin.getHost()) || origin.getPort() < 1
                || origin.getRawUserInfo() != null || origin.getQuery() != null || origin.getFragment() != null
                || !(origin.getPath().isEmpty() || "/".equals(origin.getPath()))) {
            throw new ValidationException(ResourceErrorCode.AUTHORITY_ENDPOINT_INVALID);
        }
        this.origin = origin;
        this.json = json;
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    }

    /** 回源响应须固定到同一用途、发行、卡片版本及素材。 */
    Ticket authorize(ReferenceAssets.Key key, String token) throws IOException, InterruptedException {
        var endpoint = origin.resolve("/api/v2/knowledge/reference/releases/" + key.sequence() + "/illustrations/"
                + key.knowledgeId() + "/" + key.version() + "/" + key.assetId());
        var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(4))
                .header("Authorization", "Bearer " + token).GET().build();
        var reply = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (reply.statusCode() == 404) {
            return null;
        }
        if (reply.statusCode() == 403) {
            throw new ScopeRejected();
        }
        if (reply.statusCode() != 200 || reply.body().length > 2048) {
            throw new InfrastructureException(ResourceErrorCode.AUTHORITY_RECEIPT_UNAVAILABLE);
        }
        var data = json.readTree(reply.body());
        if (data.path("sequence").asInt() != key.sequence() || data.path("version").asInt() != key.version()
                || !key.knowledgeId().equals(data.path("knowledgeId").asString(""))
                || !key.assetId().equals(data.path("assetId").asString(""))
                || !"AUTHORIZED_RESEARCH".equals(data.path("reuse").asString(""))) {
            throw new InfrastructureException(ResourceErrorCode.AUTHORITY_REFERENCE_MISMATCH);
        }
        var digests = reply.headers().allValues(ExplorationBatchProjection.MEDIA_CONTENT_SHA256);
        if (digests.isEmpty()) return new Ticket(null);
        if (digests.size() != 1 || !digests.getFirst().matches("[a-f0-9]{64}")) {
            throw new InfrastructureException(ResourceErrorCode.AUTHORITY_REFERENCE_MISMATCH);
        }
        return new Ticket(digests.getFirst());
    }

    @Override
    public void close() {
        http.close();
    }

    /** 早期引用以本地冻结清单确定内容地址。原生批次由权威返回同一精确引用的内容地址。 */
    record Ticket(String digest) {}

    static final class ScopeRejected extends IOException {}
}
