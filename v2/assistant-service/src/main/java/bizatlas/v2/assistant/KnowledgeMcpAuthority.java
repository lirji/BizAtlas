package bizatlas.v2.assistant;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.ValidationException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 将 STDIO 读取转到本机 Authority，所有请求沿用同一进程在启动时取得的个人凭据。 */
final class KnowledgeMcpAuthority {
    private static final String ROOT = "/api/v2/knowledge/reference/releases";
    private static final String PROJECTS = "/api/v2/planning/projects";
    private static final String REFERENCE_WORKSPACE = "reference";
    private static final int MAX_RESPONSE_BYTES = 4_000_000;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration CALL_TIMEOUT = Duration.ofSeconds(12);
    static final String PURPOSE = "RESEARCH";
    private final ObjectMapper json;
    private final String bearer;
    private final java.net.http.HttpClient http = ReferenceAssistant.transport();

    KnowledgeMcpAuthority(ObjectMapper json, String bearer) {
        this.json = json;
        this.bearer = bearer;
    }

    /** 显式或缺省发行都固定到具体发行，并保留当前策略修订作为本次读取边界。 */
    Call pin(Long sequence) throws IOException, InterruptedException {
        var call = operation();
        var receipt = sequence == null ? call.request("/head", null) : call.membership(sequence);
        long actual = receipt.path("sequence").asLong(0);
        if (actual < 1 || (sequence != null && actual != sequence) || !receipt.path("policyEpoch").isIntegralNumber()) {
            throw new BusinessException(AssistantErrorCode.CATALOG_REFERENCE_MISMATCH);
        }
        call.sequence = actual;
        call.epoch = receipt.path("policyEpoch").longValue();
        return call;
    }

    /** 个人及团队修订的实际工作空间在 Planning 的证据响应中确定。 */
    JsonNode projectEvidence(String key, long revision, String workspace) throws IOException, InterruptedException {
        String path = PROJECTS + "/" + key + "/revisions/" + revision + "/evidence";
        return operation().planning(path + "?workspace=" + workspace, null);
    }

    private Call operation() {
        return new Call(System.nanoTime() + CALL_TIMEOUT.toNanos());
    }

    final class Call {
        private final long deadline;
        private long sequence;
        private long epoch;

        private Call(long deadline) {
            this.deadline = deadline;
        }

        long sequence() {
            return sequence;
        }

        long epoch() {
            return epoch;
        }

        JsonNode release() {
            return json.valueToTree(Map.of("sequence", sequence, "channel", "EXPLORE", "workspace", REFERENCE_WORKSPACE, "purpose", PURPOSE));
        }

        JsonNode releaseGet(String path) throws InterruptedException, IOException {
            return request("/" + sequence + path, null);
        }

        JsonNode get(String path) throws InterruptedException, IOException {
            return request(path, null);
        }

        /** 将用户搜索词发送到同样验签的本机 Search。Authority 只收到候选引用。 */
        JsonNode search(String query, String topic, String cursor) throws InterruptedException, IOException {
            var origin = ReferenceAssistant.localOrigin("BIZATLAS_V2_SEARCH_ORIGIN", "http://127.0.0.1:18813");
            String path = "/api/v2/search/reference/releases/" + sequence + "/knowledge-page?q=" + encoded(query);
            if (topic != null) path += "&topic=" + encoded(topic);
            if (cursor != null) path += "&cursor=" + encoded(cursor);
            return request(origin.resolve(path), null);
        }

        /** 读取当前个人的精确规划修订，规划服务自行验证 JWT、归属和发行。 */
        JsonNode project(String key, long revision) throws IOException, InterruptedException {
            return planning(PROJECTS + "/" + key + "/revisions/" + revision + "?workspace=" + REFERENCE_WORKSPACE, null);
        }

        /** 推荐只消费已固定的参考发行。简报通过正文发送，保持问题内容远离 URL 和请求日志。 */
        JsonNode recommendations(Map<String, Object> context) throws IOException, InterruptedException {
            return planning(PROJECTS + "/recommendations?workspace=" + REFERENCE_WORKSPACE,
                    json.writeValueAsString(Map.of("release", sequence, "context", context)));
        }

        private JsonNode planning(String path, String body) throws IOException, InterruptedException {
            var origin = ReferenceAssistant.localOrigin("BIZATLAS_V2_PLANNING_ORIGIN", "http://127.0.0.1:18822");
            return request(origin.resolve(path), body);
        }

        private String encoded(String value) {
            return URLEncoder.encode(value, StandardCharsets.UTF_8);
        }

        JsonNode releasePost(String path, Map<String, Object> body) throws InterruptedException, IOException {
            return request("/" + sequence + path, json.writeValueAsString(body));
        }

        /** 跨多个读接口的结果在交付前重验，失权或撤回期间整次读取失败。 */
        void confirm() throws InterruptedException, IOException {
            var receipt = membership(sequence);
            if (receipt.path("sequence").asLong(0) != sequence || receipt.path("policyEpoch").asLong(-1) != epoch) {
                throw new BusinessException(AssistantErrorCode.MCP_POLICY_CHANGED);
            }
        }

        private JsonNode membership(long release) throws InterruptedException, IOException {
            return request("/" + release + "/memberships/verify", "{\"references\":[]}");
        }

        private JsonNode request(String path, String body) throws IOException, InterruptedException {
            var origin = ReferenceAssistant.localOrigin("BIZATLAS_V2_AUTHORITY_ORIGIN", "http://127.0.0.1:18814");
            return request(origin.resolve(ROOT + path), body);
        }

        private JsonNode request(URI endpoint, String body) throws IOException, InterruptedException {
            if (bearer == null || bearer.isBlank()) throw new ValidationException(AssistantErrorCode.MCP_TOKEN_REQUIRED);
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) throw new java.net.http.HttpTimeoutException("MCP Authority deadline");
            var request = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofNanos(Math.min(remaining, REQUEST_TIMEOUT.toNanos())))
                    .header("Accept", "application/json").header("Authorization", "Bearer " + bearer);
            if (body == null) request.GET();
            else request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
            var response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = response.body()) {
                if (response.statusCode() != 200) {
                    var error = AssistantErrorCode.CATALOG_HTTP_ERROR;
                    throw new BusinessException(error, error.message().formatted(response.statusCode()), null);
                }
                return json.readTree(ReferenceAssistant.boundedUtf8(stream, MAX_RESPONSE_BYTES));
            }
        }
    }
}
