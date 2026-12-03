package bizatlas.v2.assistant;

import bizatlas.contract.error.ValidationException;

import bizatlas.contract.error.InfrastructureException;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

/** 以当前用户召回精确候选，模型选择证据，输出只使用二次核对的权威文本。 */
final class ReferenceAnswer {
    private static final String PROMPT = "reference-search-evidence-v1";
    private static final int MAX_RESULTS = 4;
    private static final Duration EVIDENCE_TIMEOUT = Duration.ofSeconds(10);
    static final int MAX_QUERY_LENGTH = 128;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<String, Object> SCHEMA = Map.of("type", "object", "additionalProperties", false,
            "required", List.of("positions"), "properties", Map.of("positions", Map.of("type", "array", "maxItems", 3,
                    "items", Map.of("type", "integer", "minimum", 1, "maximum", MAX_RESULTS))));

    private ReferenceAnswer() {}

    /** 只接受一个检索问题，查询长度与搜索服务一致。 */
    static String readQuestion(InputStream body) throws IOException {
        var input = JSON.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(ReferenceAssistant.boundedUtf8(body, 4096));
        if (input == null || !input.isObject() || input.size() != 1 || !input.path("question").isTextual()) {
            throw new ValidationException(AssistantErrorCode.QUESTION_REQUIRED);
        }
        String question = ReferenceAssistant.question(input.path("question").asText());
        if (question.length() > MAX_QUERY_LENGTH) {
            throw new ValidationException(AssistantErrorCode.SEARCH_QUESTION_TOO_LONG);
        }
        return question;
    }

    /** 检索、知识正文与生成后检查均沿用调用者 JWT，令牌不进入模型输入。 */
    static Receipt answer(long sequence, String question, String token) throws Exception {
        return answer(sequence, question, token, state -> {});
    }

    /** 状态回调仅交付阶段编码，证据需要等最终权威复验。 */
    static Receipt answer(long sequence, String question, String token, ProgressSink progress) throws Exception {
        return answer(sequence, question, token, List.of(), progress);
    }

    /** 追问可使用已授权会话自己的先前问题，旧回答内容不进入新模型请求。 */
    static Receipt answer(long sequence, String question, String token, List<String> previous, ProgressSink progress) throws Exception {
        return answer(sequence, question, token, previous, progress, false, false, usage -> {});
    }

    /** 供应商外传授权来自当前请求，历史入口沿用本机模型。 */
    static Receipt answer(long sequence, String question, String token, List<String> previous, ProgressSink progress,
                          boolean externalAuthorized, boolean streaming, Consumer<LocalIntentModel.Usage> recordUsage) throws Exception {
        var search = ReferenceAssistant.localOrigin("BIZATLAS_V2_SEARCH_ORIGIN", "http://127.0.0.1:18813");
        var authority = ReferenceAssistant.localOrigin("BIZATLAS_V2_AUTHORITY_ORIGIN", "http://127.0.0.1:18814");
        try (var client = ReferenceAssistant.transport()) {
            progress.update(Stage.SEARCHING);
            String query = question;
            if (!previous.isEmpty() && query.length() < MAX_QUERY_LENGTH - 1) {
                query += " " + previous.getLast();
                int end = Math.min(query.length(), MAX_QUERY_LENGTH);
                query = query.substring(0, Character.isHighSurrogate(query.charAt(end - 1)) ? end - 1 : end);
            }
            boolean rerank = RerankProvider.enabled();
            var candidates = search(sequence, query, token, client, search,
                    rerank ? RerankProvider.CANDIDATE_LIMIT : MAX_RESULTS);
            if (candidates.isEmpty()) {
                return new Receipt(sequence, PROMPT, Status.INSUFFICIENT_EVIDENCE, List.of(), null);
            }
            var references = rerank && candidates.size() > MAX_RESULTS
                    ? RerankProvider.top(query, candidates, client,
                            (batch, timeout) -> evidence(sequence, batch, token, client, authority, timeout), MAX_RESULTS)
                    : candidates.stream().limit(MAX_RESULTS).toList();
            var original = evidence(sequence, references, token, client, authority, EVIDENCE_TIMEOUT);
            progress.update(Stage.SELECTING_EVIDENCE);
            var model = AssistantModel.forAnswer(client, JSON, externalAuthorized, streaming, recordUsage);
            // 只向模型传有界标题、摘要和本轮编号。令牌、检索回执和权威候选留在执行端。
            var excerpts = new ArrayList<Map<String, Object>>();
            for (int index = 0; index < original.size(); index++) {
                var item = original.get(index);
                excerpts.add(Map.of("number", index + 1, "title", item.path("title").asText(), "excerpt", item.path("excerpt").asText()));
            }
            Map<String, ?> promptInput = previous.isEmpty() ? Map.of("question", question, "candidates", excerpts)
                    : Map.of("question", question, "previousQuestions", previous, "candidates", excerpts);
            var completion = model.structured(ReferenceAssistant.prompt(PROMPT), JSON.writeValueAsString(promptInput), SCHEMA);
            if (model instanceof LocalIntentModel) {
                recordUsage.accept(completion.usage());
            }
            var positions = selected(completion.json(), original.size());
            progress.update(Stage.VERIFYING_SOURCES);
            try {
                // 等待模型期间可能撤回或失权。披露前重查完整候选，以保证最终文本仍来自同一权威回执。
                if (!original.equals(evidence(sequence, references, token, client, authority, EVIDENCE_TIMEOUT))) {
                    throw new GraphExplanation.SourceChanged();
                }
            } catch (EvidenceUnavailable changed) {
                if (changed.status == 404) {
                    throw new GraphExplanation.SourceChanged();
                }
                throw changed;
            }
            var returned = positions.stream().map(position -> {
                var item = original.get(position - 1);
                return new Context(item.path("reference"), item.path("title").asText(), item.path("excerpt").asText(),
                        item.path("truncated").asBoolean());
            }).toList();
            return new Receipt(sequence, PROMPT, returned.isEmpty() ? Status.INSUFFICIENT_EVIDENCE : Status.REFERENCES,
                    returned, completion.usage());
        }
    }

    static List<String> search(long sequence, String question, String token, HttpClient client, URI origin, int limit)
            throws IOException, InterruptedException {
        var target = origin.resolve("/api/v2/search/reference/releases/" + sequence + "/knowledge?limit="
                + limit + "&q=" + URLEncoder.encode(question, StandardCharsets.UTF_8));
        var response = read(client, request(target, token).GET().build());
        var rows = response.path("references");
        if (response.path("sequence").asLong() != sequence || !rows.isArray() || rows.size() > limit) {
            throw new InfrastructureException(AssistantErrorCode.SEARCH_RECEIPT_OUT_OF_SCOPE);
        }
        var references = new ArrayList<String>();
        for (var row : rows) {
            if (!row.path("version").isIntegralNumber()) {
                throw new InfrastructureException(AssistantErrorCode.SEARCH_VERSION_MISSING);
            }
            references.add(reference(row));
        }
        if (new HashSet<>(references).size() != references.size()) {
            throw new InfrastructureException(AssistantErrorCode.SEARCH_REFERENCE_DUPLICATE);
        }
        return List.copyOf(references);
    }

    private static List<JsonNode> evidence(long sequence, List<String> references, String token, HttpClient client, URI origin,
                                           Duration timeout)
            throws IOException, InterruptedException {
        var target = origin.resolve("/api/v2/knowledge/reference/releases/" + sequence + "/answer-evidence");
        var input = JSON.writeValueAsBytes(Map.of("references", references));
        var response = read(client, request(target, token).timeout(timeout).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(input)).build());
        var rows = response.path("evidence");
        if (response.path("sequence").asLong() != sequence || !rows.isArray() || rows.size() != references.size()) {
            throw new InfrastructureException(AssistantErrorCode.AUTHORITY_CANDIDATES_INCOMPLETE);
        }
        var result = new ArrayList<JsonNode>();
        for (int index = 0; index < references.size(); index++) {
            var row = rows.get(index);
            var ref = row.path("reference");
            if (ref.path("sequence").asLong() != sequence || !references.get(index).equals(reference(ref))
                    || !row.path("title").isTextual() || !row.path("excerpt").isTextual() || !row.path("truncated").isBoolean()
                    || !row.path("inputSha256").asText("").matches("[a-f0-9]{64}")) {
                throw new InfrastructureException(AssistantErrorCode.AUTHORITY_EVIDENCE_MISMATCH);
            }
            result.add(row);
        }
        return List.copyOf(result);
    }

    private static String reference(JsonNode value) throws IOException {
        String id = value.path("knowledgeId").asText("");
        String version = value.path("version").asText("");
        if (id.length() > 191 || !id.matches("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+")
                || !ReferenceAssistant.validExactNumber(version)) {
            throw new InfrastructureException(AssistantErrorCode.AUTHORITY_REFERENCE_INVALID);
        }
        return id + "@" + version;
    }

    private static List<Integer> selected(JsonNode value, int candidates) throws IOException {
        var positions = value.path("positions");
        if (value.size() != 1 || !positions.isArray() || positions.size() > 3) {
            throw new InfrastructureException(ModelErrorCode.EVIDENCE_SELECTION_INVALID);
        }
        var result = new ArrayList<Integer>();
        for (var item : positions) {
            int position = item.asInt(0);
            if (!item.isIntegralNumber() || !item.canConvertToInt() || position < 1 || position > candidates || result.contains(position)) {
                throw new InfrastructureException(ModelErrorCode.EVIDENCE_ID_UNKNOWN);
            }
            result.add(position);
        }
        return result;
    }

    private static HttpRequest.Builder request(URI endpoint, String token) {
        return HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + token);
    }

    private static JsonNode read(HttpClient client, HttpRequest request) throws IOException, InterruptedException {
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var input = response.body()) {
            if (response.statusCode() != 200) {
                throw new EvidenceUnavailable(response.statusCode());
            }
            var parsed = JSON.readTree(ReferenceAssistant.boundedUtf8(input, 64 * 1024));
            if (parsed == null || !parsed.isObject()) {
                throw new InfrastructureException(AssistantErrorCode.UPSTREAM_RECEIPT_INCOMPLETE);
            }
            return parsed;
        }
    }

    static final class EvidenceUnavailable extends IOException {
        final int status;

        EvidenceUnavailable(int status) {
            super("助手检索证据不可用");
            this.status = status;
        }
    }

    enum Status { REFERENCES, INSUFFICIENT_EVIDENCE }
    enum Stage { SEARCHING, SELECTING_EVIDENCE, VERIFYING_SOURCES }
    interface ProgressSink { void update(Stage state) throws IOException; }
    record Context(JsonNode reference, String title, String excerpt, boolean truncated) {}
    record Receipt(long sequence, String promptVersion, Status status, List<Context> evidence, LocalIntentModel.Usage model) {}
}
