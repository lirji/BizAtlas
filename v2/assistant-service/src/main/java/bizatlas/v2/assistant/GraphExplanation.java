package bizatlas.v2.assistant;

import bizatlas.contract.error.SystemException;

import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

/** 业务解释保留每条关系的取证、原始条件与可追溯版本。 */
final class GraphExplanation {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PROMPT_VERSION = "graph-explanation-v1";
    private static final Map<String, Object> OUTPUT_SCHEMA = Map.of("type", "object", "additionalProperties", false,
            "required", List.of("focus"), "properties", Map.of("focus", Map.of("type", "string",
                    "enum", Arrays.stream(Focus.values()).map(Focus::name).toList())));

    private GraphExplanation() {}

    /** 模型识别解释侧重，业务理由与条件来自经过二次校验的实际路径。 */
    static void answer(String release, String root, String target) throws Exception {
        try (var local = ReferenceAssistant.transport()) {
            var result = explain(local, release, root, target, ReferenceAssistant.question(), System.getenv("BIZATLAS_V2_AI_GRAPH_BEARER"),
                    AssistantModel.cliExternalEnabled(), null);
            System.out.println(JSON.writeValueAsString(result));
        }
    }

    /** 同时供命令和在线读取使用，所有引用在提交响应之前复核。 */
    static Receipt explain(HttpClient local, String release, String root, String target, String question, String bearer,
                           boolean externalAuthorized, Jwt caller) throws Exception {
        question = ReferenceAssistant.question(question);
        var evidence = GraphReference.path(local, release, root, target, bearer);
        var steps = verifiedSteps(evidence.path("paths").path(0));
        AssistantModel.Completion response = null;
        Focus focus = Focus.RELATIONSHIP;
        try (var client = externalAuthorized ? ReferenceAssistant.transport() : null) {
            var model = AssistantModelRouter.deployed().available(client, JSON, caller,
                    externalAuthorized && !ConversationBusinessTools.usesLocalInputs(question), AssistantModelRouter.Task.GRAPH_EXPLANATION,
                    caller == null ? AssistantModelRouter.Selection.DEEPSEEK : AssistantModelRouter.Selection.AUTO,
                    false, false, usage -> {}, release + "\n" + evidence.path("graphSha256").asString());
            // 模型只需要主题和关系方向，完整规则条件保留在已授权响应侧。
            if (model != null) {
                var subjects = steps.stream().map(step -> Map.of("from", step.sourceTitle(), "to", step.targetTitle(),
                        "relation", step.relationType())).toList();
                var candidate = model.structured(ReferenceAssistant.prompt(PROMPT_VERSION),
                        JSON.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                                .writeValueAsString(Map.of("question", question, "path", subjects)), OUTPUT_SCHEMA);
                focus = checkedFocus(candidate.json());
                response = candidate;
            }
        } catch (SystemException failure) {
            // 模型响应无效时，由已核对的原始关系生成确定性说明。
        }
        try {
            if (!evidence.equals(GraphReference.path(local, release, root, target, bearer))) {
                throw new SourceChanged();
            }
        } catch (GraphReference.EvidenceUnavailable dependency) {
            if (dependency.status == 404) {
                throw new SourceChanged();
            }
            throw dependency;
        }
        String summary = "从%s到%s有 %d 条已核对的业务关系。".formatted(
                steps.getFirst().sourceTitle(), steps.getLast().targetTitle(), steps.size());
        String missing = steps.stream().anyMatch(step -> step.conditions() == null)
                ? "部分关系的生效条件尚未登记，请结合项目实际规则核对。" : null;
        Answer result = focus == Focus.OUT_OF_SCOPE
                ? new Answer(focus, "该路径的证据不足以回答这个问题。", List.of(), null)
                : new Answer(focus, summary, steps, missing);
        return new Receipt(PROMPT_VERSION, evidence.path("sequence").asLong(), evidence.path("graphSha256").asString(),
                result, response == null ? null : response.usage());
    }

    private static Focus checkedFocus(JsonNode value) {
        if (value.size() == 1 && value.path("focus").isString()) {
            try {
                return Focus.valueOf(value.path("focus").asString());
            } catch (IllegalArgumentException unknown) {
                // 未登记的任务编码不能影响业务回答。
            }
        }
        throw new SystemException(ModelErrorCode.GRAPH_EXPLANATION_FOCUS_INVALID);
    }

    private static List<Step> verifiedSteps(JsonNode path) {
        var result = new ArrayList<Step>();
        var nodes = path.path("nodes");
        var edges = path.path("edges");
        for (int index = 0; index < edges.size(); index++) {
            var source = nodes.path(index);
            var target = nodes.path(index + 1);
            var edge = edges.path(index);
            String sourceRef = required(source, "ref");
            String targetRef = required(target, "ref");
            if (!sourceRef.equals(required(edge, "source")) || !targetRef.equals(required(edge, "target"))) {
                throw new SystemException(AssistantErrorCode.GRAPH_DIRECTION_MISMATCH);
            }
            var conditions = edge.get("conditions");
            boolean hasConditions = conditions != null && !conditions.isNull()
                    && (!(conditions.isObject() || conditions.isArray()) || !conditions.isEmpty())
                    && (!conditions.isString() || !conditions.asString().isBlank());
            result.add(new Step(required(edge, "ref"), required(edge, "type"), sourceRef, required(source, "title"),
                    targetRef, required(target, "title"), edge.path("reason").asString(null), hasConditions ? conditions : null));
        }
        return List.copyOf(result);
    }

    private static String required(JsonNode object, String key) {
        var value = object.path(key);
        if (!value.isString() || value.asString().isBlank()) {
            throw new SystemException(AssistantErrorCode.GRAPH_EVIDENCE_INCOMPLETE);
        }
        return value.asString();
    }

    enum Focus { RELATIONSHIP, CONDITIONS, DESIGN_REFERENCE, OUT_OF_SCOPE }
    record Step(String relationRef, String relationType, String sourceRef, String sourceTitle, String targetRef,
                String targetTitle, String reason, JsonNode conditions) {}
    record Answer(Focus focus, String summary, List<Step> steps, String conditionsToConfirm) {}
    record Receipt(String promptVersion, long sequence, String graphSha256, Answer answer, AssistantModel.Usage model) {}

    static final class SourceChanged extends IllegalStateException {
        SourceChanged() {
            super("生成期间图谱证据已变化");
        }
    }
}
