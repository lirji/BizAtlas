package bizatlas.v2.assistant;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import bizatlas.contract.error.ValidationException;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 单轮模型工具选择最多执行一个只读用例，由权威服务重新验证当前调用者。 */
final class AssistantReadTools {
    private static final int TOOL_ARGUMENT_LIMIT = 4096;
    private static final int SEARCH_LIMIT = 4;
    private static final String PROMPT = "reference-tools-v1";
    private static final ObjectMapper JSON = new ObjectMapper();

    private AssistantReadTools() {}

    /**
     * 用模型选择本轮只读工具，再按注册参数及原调用者授权执行。无有效选择时返回无证据结果。
     * 规划也只读取指定修订，公式则按已授权的精确版本做确定性计算。
     */
    static Receipt read(long release, String question, Jwt caller) throws Exception {
        var scopes = new JwtGrantedAuthoritiesConverter().convert(caller).stream().map(GrantedAuthority::getAuthority).toList();
        var tools = Arrays.stream(ReadTool.values()).filter(tool -> tool.authorized(scopes)).toList();
        if (tools.isEmpty()) {
            throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
        }
        try (var client = ReferenceAssistant.transport()) {
            var local = new LocalIntentModel(client,
                    ReferenceAssistant.localOrigin("BIZATLAS_V2_AI_OLLAMA_ORIGIN", "http://127.0.0.1:11434"),
                    JSON, System.getenv().getOrDefault("BIZATLAS_V2_AI_MODEL", "qwen3:8b"), Duration.ofSeconds(16), 384, 4096);
            var calls = local.tools(ReferenceAssistant.prompt(PROMPT), question, tools.stream().map(ReadTool::definition).toList());
            var call = verifiedChoice(calls, tools);
            if (call == null) {
                return new Receipt(release, Status.NEEDS_INPUT, null, null);
            }
            var data = execute(call.tool(), release, call.arguments(), caller.getTokenValue(), client);
            return new Receipt(release, Status.EVIDENCE, call.tool().wireName, data);
        }
    }

    /** 模型不能越过允许列表、调用次数和严格参数格式。 */
    static Choice verifiedChoice(List<AssistantMessage.ToolCall> calls, List<ReadTool> tools) {
        if (calls.isEmpty()) {
            return null;
        }
        if (calls.size() != 1) {
            throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
        }
        var raw = calls.getFirst();
        var tool = tools.stream().filter(item -> item.wireName.equals(raw.name())).findFirst()
                .orElseThrow(() -> new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED));
        if (raw.arguments() == null || raw.arguments().length() > TOOL_ARGUMENT_LIMIT) {
            throw new ValidationException(ModelErrorCode.TOOL_ARGUMENTS_INVALID);
        }
        var args = JSON.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(raw.arguments());
        if (args == null || !args.isObject() || args.size() != tool.properties.size()
                || !args.propertyNames().containsAll(tool.properties.keySet())) {
            throw new ValidationException(ModelErrorCode.TOOL_ARGUMENTS_INVALID);
        }
        return new Choice(tool, args);
    }

    private static Object execute(ReadTool tool, long release, JsonNode args, String token, HttpClient client) throws Exception {
        String sequence = Long.toString(release);
        return switch (tool) {
            case SEARCH -> ReferenceAnswer.search(release, text(args, "query", ReferenceAnswer.MAX_QUERY_LENGTH),
                    token, client, ReferenceAssistant.localOrigin("BIZATLAS_V2_SEARCH_ORIGIN", "http://127.0.0.1:18813"), SEARCH_LIMIT);
            case GRAPH -> GraphReference.path(sequence, text(args, "root", 203), text(args, "target", 203), token);
            case FORMULA -> ReferenceFormula.compute(sequence, text(args, "knowledgeId", 191),
                    Long.toString(number(args, "version")), text(args, "label", 128), args.path("facts"), token);
            case PROJECT -> project(release, text(args, "key", 36), number(args, "revision"), token, client);
        };
    }

    private static JsonNode project(long release, String key, long revision, String token, HttpClient client) throws Exception {
        if (!key.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}") || revision > Integer.MAX_VALUE) {
            throw new ValidationException(ModelErrorCode.TOOL_ARGUMENTS_INVALID);
        }
        var target = ReferenceAssistant.localOrigin("BIZATLAS_V2_PLANNING_ORIGIN", "http://127.0.0.1:18822")
                .resolve("/api/v2/planning/projects/" + key + "/revisions/" + revision);
        var request = HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(7)).header("Authorization", "Bearer " + token).GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            if (response.statusCode() != 200) {
                throw new ReferenceAnswer.EvidenceUnavailable(response.statusCode());
            }
            var result = JSON.readTree(ReferenceAssistant.boundedUtf8(body, 64 * 1024));
            if (!key.equals(result.path("key").asText()) || result.path("revision").asLong() != revision
                    || result.path("release").asLong() != release || !result.path("context").isObject()) {
                throw new ReferenceAnswer.EvidenceUnavailable(404);
            }
            return result;
        }
    }

    private static String text(JsonNode args, String key, int max) {
        var field = args.path(key);
        String value = field.asString("");
        if (!field.isTextual() || value.isBlank() || value.length() > max) {
            throw new ValidationException(ModelErrorCode.TOOL_ARGUMENTS_INVALID);
        }
        return value;
    }

    private static long number(JsonNode args, String key) {
        var field = args.path(key);
        if (!field.isIntegralNumber() || !field.canConvertToLong() || field.asLong() < 1) {
            throw new ValidationException(ModelErrorCode.TOOL_ARGUMENTS_INVALID);
        }
        return field.asLong();
    }

    enum ReadTool {
        SEARCH("search_reference_knowledge", "按业务问题搜索当前发行的知识。", Set.of("knowledge.search.read", "knowledge.membership.read"),
                Map.of("query", "string")),
        GRAPH("read_reference_path", "读取两个已给出 id@version 的精确知识关系路径。", Set.of("knowledge.membership.read"),
                Map.of("root", "string", "target", "string")),
        FORMULA("calculate_reference_formula", "对已给出的知识、公式和数值执行确定性计算。", Set.of("assistant.calculate", "knowledge.membership.read"),
                Map.of("knowledgeId", "string", "version", "integer", "label", "string", "facts", "object")),
        PROJECT("read_project_revision", "读取调用者本人项目的已知 UUID 和历史修订号。", Set.of("planning.read"),
                Map.of("key", "string", "revision", "integer"));

        private final String wireName;
        private final String description;
        private final Set<String> scopes;
        private final Map<String, String> properties;

        ReadTool(String wireName, String description, Set<String> scopes, Map<String, String> properties) {
            this.wireName = wireName;
            this.description = description;
            this.scopes = scopes;
            this.properties = properties;
        }

        boolean authorized(List<String> granted) {
            return scopes.stream().allMatch(scope -> granted.contains("SCOPE_" + scope));
        }

        ToolCallback definition() {
            var fields = JSON.createObjectNode();
            properties.forEach((name, type) -> fields.putObject(name).put("type", type));
            var schema = JSON.createObjectNode().put("type", "object").put("additionalProperties", false);
            schema.set("properties", fields);
            schema.set("required", JSON.valueToTree(properties.keySet()));
            return FunctionToolCallback.builder(wireName, (Map<String, Object> input) -> {
                throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
            }).inputType(Map.class).inputSchema(schema.toString()).description(description).build();
        }
    }

    enum Status { NEEDS_INPUT, EVIDENCE }
    record Choice(ReadTool tool, JsonNode arguments) {}
    record Receipt(long sequence, Status status, String tool, Object evidence) {}
}
