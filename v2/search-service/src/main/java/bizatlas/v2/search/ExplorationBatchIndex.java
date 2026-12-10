package bizatlas.v2.search;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.contracts.EventSchema;
import bizatlas.v2.contracts.ExplorationBatchEvent;
import bizatlas.v2.contracts.ExplorationBatchProjection;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 日常搜索索引内保存完整发行的不可变快照。独立标记只在全部条目可搜索后推进。 */
final class ExplorationBatchIndex implements AutoCloseable {
    static final String DOCUMENT = "BATCH_DOCUMENT";
    static final String STAGED = "BATCH_STAGED";
    static final String PUBLISHED = "BATCH_PUBLISHED";
    static final String RETIRED = "BATCH_RETIRED";
    private static final String MARKER_IDENTITY = "projection.exploration-batch";
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+");
    private static final int PAGE = 100;
    private static final int RETRIES = 4;
    private static final Duration TIMEOUT = Duration.ofSeconds(6);
    private static final int REPLY_LIMIT = 16 * 1024 * 1024;
    private final ObjectMapper json;
    private final URI index;
    private final String writeKey;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    ExplorationBatchIndex(ObjectMapper json, URI origin, String index, String writeKey) {
        if (!SearchEndpoint.isAllowed(origin) || !"127.0.0.1".equals(origin.getHost())
                || !PublicationProjection.allowedIndex(index) || !writeKey.matches("[A-Za-z0-9+/=]{1,512}")) {
            throw new ValidationException(SearchProjectionErrorCode.CONFIGURATION_INVALID);
        }
        this.json = json;
        this.index = origin.resolve("/" + index);
        this.writeKey = writeKey;
    }

    /** 阶段回执来自实际索引。撤回以 CAS 墓碑封存本代，迟到的重试无法恢复选择指针。 */
    void apply(ExplorationBatchEvent event, ExplorationBatchProjection.Input input) throws IOException, InterruptedException {
        if (event.withdrawn()) {
            updateMarker(event, input.sha256(), RETIRED);
            return;
        }
        var documents = documents(event, input);
        for (int from = 0; from < documents.size(); from += PAGE) {
            var part = documents.subList(from, Math.min(from + PAGE, documents.size()));
            write(part);
            verify(part);
        }
        awaitVisible(event, input.sha256(), documents.size());
        updateMarker(event, input.sha256(), EventSchema.BATCH_PREPARED.type().equals(event.type()) ? STAGED : PUBLISHED);
    }

    private List<Document> documents(ExplorationBatchEvent event, ExplorationBatchProjection.Input input) throws InfrastructureException {
        var result = new ArrayList<Document>(input.rows().size());
        var ids = new HashSet<String>();
        for (var row : input.rows()) {
            var id = row.path("knowledgeId").asString("");
            var version = row.path("version");
            var sha = row.path("inputSha256").asString("");
            if (id.length() > 191 || !ID.matcher(id).matches() || !ids.add(id) || !version.isIntegralNumber()
                    || version.asLong() < 1 || version.asLong() > 0xffff_ffffL || !sha.matches("[a-f0-9]{64}")
                    || !row.path("title").isString() || !row.path("indexedText").isString()
                    || !row.path("truncated").isBoolean()) throw unavailable();
            var document = Map.<String, Object>ofEntries(
                    Map.entry("workspace", event.workspace()), Map.entry("sequence", event.candidateRelease()),
                    Map.entry("knowledgeId", id), Map.entry("version", version.asLong()), Map.entry("state", DOCUMENT),
                    Map.entry("eventId", input.sha256()), Map.entry("inputSha256", sha),
                    Map.entry("title", row.path("title").asString()), Map.entry("indexedText", row.path("indexedText").asString()),
                    Map.entry("truncated", row.path("truncated").asBoolean()));
            result.add(new Document("batch-" + event.candidateRelease() + "-" + input.sha256() + "-" + id, document));
        }
        return result;
    }

    private void write(List<Document> documents) throws IOException, InterruptedException {
        var bulk = new StringBuilder();
        for (var item : documents) {
            bulk.append(json.writeValueAsString(Map.of("index", Map.of("_id", item.id())))).append('\n');
            bulk.append(json.writeValueAsString(item.source())).append('\n');
        }
        var reply = send("/_bulk?filter_path=errors,items.index.status", "POST", "application/x-ndjson",
                HttpRequest.BodyPublishers.ofString(bulk.toString()), 200);
        var items = reply.path("items");
        if (reply.path("errors").asBoolean(true) || !items.isArray() || items.size() != documents.size()) throw unavailable();
        for (var item : items) {
            int status = item.path("index").path("status").asInt();
            if (status != 200 && status != 201) throw unavailable();
        }
    }

    /** 写入计数不足以证明索引内容。逐条比较实际 _source，并等待自然刷新后才登记可查。 */
    private void verify(List<Document> documents) throws IOException, InterruptedException {
        var reply = send("/_mget", "POST", Map.of("ids", documents.stream().map(Document::id).toList()), 200);
        var rows = reply.path("docs");
        if (!rows.isArray() || rows.size() != documents.size()) throw unavailable();
        for (int i = 0; i < documents.size(); i++) {
            var expected = documents.get(i);
            var row = rows.get(i);
            if (!row.path("found").asBoolean() || !row.path("_id").asString("").equals(expected.id())
                    || !json.readTree(json.writeValueAsBytes(expected.source())).equals(row.path("_source"))) throw unavailable();
        }
    }

    private void awaitVisible(ExplorationBatchEvent event, String digest, int expected) throws IOException, InterruptedException {
        var query = Map.of("query", Map.of("bool", Map.of("filter", List.of(
                Map.of("term", Map.of("state", DOCUMENT)), Map.of("term", Map.of("sequence", event.candidateRelease())),
                Map.of("term", Map.of("eventId", digest))))));
        for (int attempt = 0; attempt < RETRIES; attempt++) {
            var reply = send("/_count", "POST", query, 200);
            if (reply.path("count").asInt(-1) == expected && reply.path("_shards").path("failed").asInt(-1) == 0) return;
            Thread.sleep(500);
        }
        throw unavailable();
    }

    private void updateMarker(ExplorationBatchEvent event, String digest, String state) throws IOException, InterruptedException {
        String id = markerId(event.candidateRelease());
        var source = Map.of("workspace", event.workspace(), "sequence", event.candidateRelease(), "knowledgeId", MARKER_IDENTITY,
                "version", 1, "state", state, "eventId", event.sha256(), "inputSha256", digest, "policyEpoch", event.policyEpoch());
        for (int attempt = 0; attempt < RETRIES; attempt++) {
            var previous = send("/_doc/" + id, "GET", null, 200, 404);
            var stored = previous.path("_source");
            String suffix = "/_create/" + id;
            if (previous.path("found").asBoolean()) {
                if (!event.sha256().equals(stored.path("eventId").asString(""))) throw unavailable();
                String former = stored.path("state").asString("");
                long epoch = stored.path("policyEpoch").asLong();
                if (RETIRED.equals(former)) {
                    if (RETIRED.equals(state)) return;
                    throw unavailable();
                }
                if (PUBLISHED.equals(former) && STAGED.equals(state)) return;
                if (epoch > event.policyEpoch()) throw unavailable();
                if (former.equals(state) && digest.equals(stored.path("inputSha256").asString("")) && epoch == event.policyEpoch()) return;
                suffix = "/_doc/" + id + "?if_seq_no=" + previous.path("_seq_no").asLong()
                        + "&if_primary_term=" + previous.path("_primary_term").asLong();
            }
            var update = send(suffix, "PUT", source, 200, 201, 409);
            if (update.path("result").asString("").matches("created|updated")) return;
        }
        throw unavailable();
    }

    static String markerId(long sequence) {
        return "batch-release-" + sequence;
    }

    private JsonNode send(String path, String method, Map<String, ?> body, int... expected) throws IOException, InterruptedException {
        var payload = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body));
        return send(path, method, "application/json", payload, expected);
    }

    private JsonNode send(String path, String method, String contentType, HttpRequest.BodyPublisher payload, int... expected)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create(index + path)).timeout(TIMEOUT)
                .header("Authorization", "ApiKey " + writeKey).header("Content-Type", contentType).method(method, payload).build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            boolean accepted = false;
            for (int status : expected) {
                if (response.statusCode() == status) accepted = true;
            }
            var bytes = body.readNBytes(REPLY_LIMIT + 1);
            if (!accepted || bytes.length > REPLY_LIMIT) throw unavailable();
            return json.readTree(bytes);
        }
    }

    private static InfrastructureException unavailable() {
        return new InfrastructureException(SearchProjectionErrorCode.INDEX_INSTALL_FAILED);
    }

    @Override
    public void close() {
        http.close();
    }

    private record Document(String id, Map<String, Object> source) {}
}
