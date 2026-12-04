package bizatlas.v2.assistant;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import bizatlas.contract.error.ValidationException;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 单轮工具编排只执行允许的读取。各服务复核调用者，多工具结果另核对共同策略修订。 */
final class AssistantReadTools {
    private static final int TOOL_ARGUMENT_LIMIT = 4096;
    private static final int MAX_TOOL_READS = 3;
    private static final int SEARCH_LIMIT = 4;
    private static final int GRAPH_REFERENCE_LENGTH = 203;
    private static final int KNOWLEDGE_ID_LENGTH = 191;
    private static final int FORMULA_LABEL_LENGTH = 128;
    private static final int PROJECT_KEY_LENGTH = 36;
    private static final String PROMPT = "reference-tools-v1";
    private static final String MULTIPLE_PROMPT = "reference-multiple-tools-v1";
    private static final String MEMBERSHIP_SCOPE = "SCOPE_knowledge.membership.read";
    private static final String FUNCTION_CALL = "function";
    private static final String MEMBERSHIP_CHECK = "/api/v2/knowledge/reference/releases/%d/memberships/verify";
    private static final String EMPTY_REFERENCES = "{\"references\":[]}";
    private static final Duration AUTHORITY_TIMEOUT = Duration.ofSeconds(5);
    private static final ObjectMapper JSON = new ObjectMapper();

    private AssistantReadTools() {}

    /**
     * 用模型选择本轮只读工具，再按注册参数及原调用者授权执行。无有效选择时返回无证据结果。
     * 规划也只读取指定修订，公式则按已授权的精确版本做确定性计算。
     */
    static Receipt read(long release, String question, Jwt caller, Consumer<AssistantModel.Usage> usage) throws Exception {
        var tools = allowedTools(scopes(caller));
        try (var client = ReferenceAssistant.transport()) {
            var model = AssistantModel.available(client, JSON, AssistantModel.maySendQuestion(caller, question), false, true, usage);
            if (model == null) return new Receipt(release, Status.NEEDS_INPUT, null, null);
            var calls = model.tools(ReferenceAssistant.prompt(PROMPT), question, tools.stream().map(ReadTool::definition).toList());
            var call = verifiedChoice(release, calls, tools);
            if (call == null) {
                return new Receipt(release, Status.NEEDS_INPUT, null, null);
            }
            var data = execute(call.tool(), release, call.arguments(), caller.getTokenValue(), client);
            return new Receipt(release, Status.EVIDENCE, call.tool().wireName, data);
        }
    }

    /** 一次执行至多三种只读工具。失权、发行变化及输入错误仍中止整个批次。 */
    static ToolBatch readMultiple(long release, String question, Jwt caller, boolean allowPartial,
                                  Consumer<AssistantModel.Usage> usage) throws Exception {
        var granted = scopes(caller);
        if (!granted.contains(MEMBERSHIP_SCOPE)) {
            throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
        }
        var tools = allowedTools(granted);
        try (var client = ReferenceAssistant.transport()) {
            String token = caller.getTokenValue();
            long before = policy(release, client, token);
            var model = AssistantModel.available(client, JSON, AssistantModel.maySendQuestion(caller, question), false, true, usage);
            if (model == null) return new ToolBatch(release, Status.NEEDS_INPUT, List.of(), List.of());
            var calls = model.tools(ReferenceAssistant.prompt(MULTIPLE_PROMPT), question, tools.stream().map(ReadTool::definition).toList());
            var choices = verifiedChoices(release, calls, tools);
            if (choices.isEmpty()) return new ToolBatch(release, Status.NEEDS_INPUT, List.of(), List.of());
            var batch = executeBatch(release, choices, allowPartial,
                    choice -> execute(choice.tool(), release, choice.arguments(), token, client));
            if (before != policy(release, client, token)) throw new GraphExplanation.SourceChanged();
            return batch;
        }
    }

    /** 对可恢复失败只返回稳定编码，故障服务的错误内容和请求参数留在该服务内。 */
    static ToolBatch executeBatch(long release, List<Choice> choices, boolean allowPartial, ToolReader reader) throws Exception {
        var evidence = new ArrayList<ToolEvidence>(choices.size());
        var omissions = new ArrayList<ToolOmission>();
        Exception failed = null;
        for (var choice : choices) {
            try {
                evidence.add(new ToolEvidence(choice.tool().wireName, reader.read(choice)));
            } catch (ReferenceAnswer.EvidenceUnavailable failure) {
                omissions.add(omission(choice, allowPartial, failure.status, failure));
                failed = failure;
            } catch (GraphReference.EvidenceUnavailable failure) {
                omissions.add(omission(choice, allowPartial, failure.status, failure));
                failed = failure;
            } catch (ReferenceFormula.FormulaUnavailable failure) {
                omissions.add(omission(choice, allowPartial, failure.status, failure));
                failed = failure;
            } catch (IOException failure) {
                omissions.add(omission(choice, allowPartial, 503, failure));
                failed = failure;
            }
        }
        if (evidence.isEmpty() && failed != null) throw failed;
        var status = omissions.isEmpty() ? Status.EVIDENCE : Status.PARTIAL_EVIDENCE;
        return new ToolBatch(release, status, List.copyOf(evidence), List.copyOf(omissions));
    }

    private static ToolOmission omission(Choice choice, boolean allowPartial, int status, Exception failure) throws Exception {
        if (allowPartial && status == 404) return new ToolOmission(choice.tool().wireName, Omission.MISSING);
        if (allowPartial && status >= 500) return new ToolOmission(choice.tool().wireName, Omission.UNAVAILABLE);
        throw failure;
    }

    @FunctionalInterface
    interface ToolReader {
        Object read(Choice choice) throws Exception;
    }

    static List<String> scopes(Jwt caller) {
        return new JwtGrantedAuthoritiesConverter().convert(caller).stream().map(GrantedAuthority::getAuthority).toList();
    }

    private static List<ReadTool> allowedTools(List<String> scopes) {
        var tools = Arrays.stream(ReadTool.values()).filter(tool -> tool.authorized(scopes)).toList();
        if (tools.isEmpty()) throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
        return tools;
    }

    /** 启动任何工具前验证整个选择，重复工具也计为越过调用预算。 */
    static List<Choice> verifiedChoices(long release, List<AssistantMessage.ToolCall> calls, List<ReadTool> tools) {
        if (calls.size() > MAX_TOOL_READS) throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
        var used = EnumSet.noneOf(ReadTool.class);
        var choices = new ArrayList<Choice>(calls.size());
        for (var call : calls) {
            var choice = verifiedChoice(release, List.of(call), tools);
            if (!used.add(choice.tool())) throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
            choices.add(choice);
        }
        return List.copyOf(choices);
    }

    /** 精确发行的策略修订随撤回及应用授权变化推进，任一变化均丢弃聚合证据。 */
    private static long policy(long release, HttpClient client, String token) throws Exception {
        var authority = ReferenceAssistant.localOrigin("BIZATLAS_V2_AUTHORITY_ORIGIN", "http://127.0.0.1:18814");
        var request = HttpRequest.newBuilder(authority.resolve(MEMBERSHIP_CHECK.formatted(release)))
                .timeout(AUTHORITY_TIMEOUT).header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(EMPTY_REFERENCES)).build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            if (response.statusCode() != 200) throw new ReferenceAnswer.EvidenceUnavailable(response.statusCode());
            var receipt = JSON.readTree(ReferenceAssistant.boundedUtf8(body, 2048));
            if (receipt.path("sequence").asLong(-1) != release || !receipt.path("policyEpoch").isIntegralNumber()
                    || !receipt.path("members").isArray() || !receipt.path("members").isEmpty()) {
                throw new ReferenceAnswer.EvidenceUnavailable(503);
            }
            return receipt.path("policyEpoch").asLong();
        }
    }

    /** 模型不能越过允许列表、调用次数和严格参数格式。 */
    static Choice verifiedChoice(long release, List<AssistantMessage.ToolCall> calls, List<ReadTool> tools) {
        if (calls.isEmpty()) {
            return null;
        }
        if (calls.size() != 1) {
            throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
        }
        var raw = calls.getFirst();
        if (!FUNCTION_CALL.equals(raw.type())) throw new ValidationException(ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED);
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
        tool.validateArguments(Long.toString(release), args);
        return new Choice(tool, args);
    }

    private static Object execute(ReadTool tool, long release, JsonNode args, String token, HttpClient client) throws Exception {
        String sequence = Long.toString(release);
        return switch (tool) {
            case SEARCH -> ReferenceAnswer.search(release, text(args, "query", ReferenceAnswer.MAX_QUERY_LENGTH),
                    token, client, ReferenceAssistant.localOrigin("BIZATLAS_V2_SEARCH_ORIGIN", "http://127.0.0.1:18813"), SEARCH_LIMIT);
            case GRAPH -> GraphReference.path(sequence, text(args, "root", GRAPH_REFERENCE_LENGTH), text(args, "target", GRAPH_REFERENCE_LENGTH), token);
            case FORMULA -> ReferenceFormula.compute(sequence, text(args, "knowledgeId", KNOWLEDGE_ID_LENGTH),
                    Long.toString(number(args, "version")), text(args, "label", FORMULA_LABEL_LENGTH), args.path("facts"), token);
            case PROJECT -> project(release, text(args, "key", PROJECT_KEY_LENGTH), number(args, "revision"), token, client);
        };
    }

    /** 同一读取用于对话和独立工具，规划服务按原调用者重新授权。 */
    static JsonNode project(long release, String key, long revision, String token, HttpClient client)
            throws IOException, InterruptedException {
        validateProject(key, revision);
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

    private static void validateProject(String key, long revision) {
        if (!key.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}") || revision < 1 || revision > Integer.MAX_VALUE) {
            throw new ValidationException(ModelErrorCode.TOOL_ARGUMENTS_INVALID);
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

        /** 在批次读取前采用各工具自己的精确输入约束，避免前项成功后才发现后项参数非法。 */
        private void validateArguments(String sequence, JsonNode input) {
            switch (this) {
                case SEARCH -> text(input, "query", ReferenceAnswer.MAX_QUERY_LENGTH);
                case GRAPH -> GraphReference.validate(sequence, text(input, "root", GRAPH_REFERENCE_LENGTH),
                        text(input, "target", GRAPH_REFERENCE_LENGTH));
                case FORMULA -> ReferenceFormula.validateInput(sequence, text(input, "knowledgeId", KNOWLEDGE_ID_LENGTH),
                        Long.toString(number(input, "version")), text(input, "label", FORMULA_LABEL_LENGTH), input.path("facts"));
                case PROJECT -> validateProject(text(input, "key", PROJECT_KEY_LENGTH), number(input, "revision"));
            }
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

    enum Status { NEEDS_INPUT, EVIDENCE, PARTIAL_EVIDENCE }
    enum Omission { MISSING, UNAVAILABLE }
    record Choice(ReadTool tool, JsonNode arguments) {}
    record Receipt(long sequence, Status status, String tool, Object evidence) {}
    record ToolEvidence(String tool, Object evidence) {}
    record ToolOmission(String tool, Omission code) {}
    record ToolBatch(long sequence, Status status, List<ToolEvidence> results,
                     @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ToolOmission> omissions) {}
}
