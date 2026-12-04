package bizatlas.v2.assistant;

import bizatlas.contract.error.SystemException;

import bizatlas.contract.error.ValidationException;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 图谱分析用同一次路径取证的精确节点及关系，模型完成后重新确认披露。 */
final class GraphReference {
    private static final String PROMPT_VERSION = "graph-intent-v1";
    private static final ObjectMapper JSON = new ObjectMapper();

    private GraphReference() {}

    /** 引用和条件由权威路径回执原样提供。模型只负责判断提问任务。 */
    static void answer(String release, String root, String target) throws Exception {
        validate(release, root, target);
        var question = ReferenceAssistant.question();
        var client = ReferenceAssistant.transport();
        var graph = ReferenceAssistant.localOrigin("BIZATLAS_V2_AI_GRAPH_ORIGIN", "http://127.0.0.1:18818");
        var bearer = System.getenv("BIZATLAS_V2_AI_GRAPH_BEARER");
        var evidence = read(client, graph, release, root, target, bearer, Duration.ofSeconds(13));
        var model = AssistantModel.available(client, JSON, AssistantModel.cliExternalEnabled(), false, false, usage -> {});
        var verdict = model == null ? null : model.classify(ReferenceAssistant.prompt(PROMPT_VERSION),
                JSON.writeValueAsString(Map.of("question", question, "root", root, "target", target)));
        if (!evidence.equals(read(client, graph, release, root, target, bearer, Duration.ofSeconds(13)))) {
            throw new SystemException(AssistantErrorCode.GRAPH_EVIDENCE_CHANGED);
        }
        System.out.println(JSON.writeValueAsString(new Receipt(PROMPT_VERSION, evidence, verdict)));
    }

    /** MCP 和其他确定性调用直接读取同一权限控制的图谱证据。 */
    static JsonNode path(String release, String root, String target) throws Exception {
        return path(release, root, target, System.getenv("BIZATLAS_V2_AI_GRAPH_BEARER"));
    }

    /** 交互式入口将已经验签的调用者凭据沿精确契约传递。 */
    static JsonNode path(String release, String root, String target, String bearer) throws Exception {
        validate(release, root, target);
        var graph = ReferenceAssistant.localOrigin("BIZATLAS_V2_AI_GRAPH_ORIGIN", "http://127.0.0.1:18818");
        try (var client = ReferenceAssistant.transport()) {
            return read(client, graph, release, root, target, bearer, Duration.ofSeconds(13));
        }
    }

    static JsonNode read(HttpClient client, URI graph, String release, String root, String target, String bearer, Duration timeout)
            throws IOException, InterruptedException {
        if (bearer == null || bearer.isBlank()) {
            throw new ValidationException(AssistantErrorCode.GRAPH_TOKEN_REQUIRED);
        }
        var endpoint = graph.resolve("/api/v2/graph/reference/releases/" + release + "/path?root="
                + URLEncoder.encode(root, StandardCharsets.UTF_8) + "&target=" + URLEncoder.encode(target, StandardCharsets.UTF_8));
        var request = HttpRequest.newBuilder(endpoint).timeout(timeout)
                .header("Authorization", "Bearer " + bearer).GET().build();
        var reply = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var input = reply.body()) {
            if (reply.statusCode() != 200) {
                throw new EvidenceUnavailable(reply.statusCode(), "图谱证据不可用，HTTP " + reply.statusCode());
            }
            var body = JSON.readTree(ReferenceAssistant.boundedUtf8(input, 128 * 1024));
            var path = body.path("paths").path(0);
            var nodes = path.path("nodes");
            var edges = path.path("edges");
            if (body.path("sequence").asLong() != Long.parseLong(release)
                    || !body.path("graphSha256").asString("").matches("[a-f0-9]{64}")
                    || !body.path("paths").isArray() || body.path("paths").size() != 1
                    || !nodes.isArray() || !edges.isArray() || edges.size() < 1 || edges.size() > 3
                    || nodes.size() != edges.size() + 1 || !root.equals(nodes.path(0).path("ref").asString(""))
                    || !target.equals(nodes.path(nodes.size() - 1).path("ref").asString(""))) {
                throw new EvidenceUnavailable(404, "没有当前可披露的精确图谱证据");
            }
            return body;
        }
    }

    static final class EvidenceUnavailable extends IllegalStateException {
        final int status;

        EvidenceUnavailable(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private static boolean exact(String ref) {
        return ref != null && ref.matches("[a-z0-9.-]{1,191}@[1-9][0-9]{0,9}")
                && ReferenceAssistant.validExactNumber(ref.substring(ref.indexOf('@') + 1));
    }

    static void validate(String release, String root, String target) {
        if (!ReferenceAssistant.validExactNumber(release) || !exact(root) || !exact(target)) {
            throw new ValidationException(AssistantErrorCode.GRAPH_INPUT_INVALID);
        }
    }

    record Receipt(String promptVersion, JsonNode evidence, AssistantModel.Verdict model) {}
}
