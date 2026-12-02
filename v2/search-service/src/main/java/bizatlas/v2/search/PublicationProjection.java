package bizatlas.v2.search;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;

import org.apache.rocketmq.client.consumer.DefaultLitePullConsumer;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.MessageExt;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 已发布卡片按精确事件回读权威后才建立可重建的搜索投影。 */
final class PublicationProjection {
    private static final String TOPIC = "bizatlas_v2_knowledge_governance";
    private static final String WITHDRAWN = "WITHDRAWN";
    private static final int MAX_EVENT_BYTES = 4096;
    private static final int MAX_DOCUMENT_BYTES = 512 * 1024;
    private static final int WRITE_ATTEMPTS = 3;
    private static final long MAX_REVISION = 0xffff_ffffL;
    private static final long FIRST_ONLINE_SEQUENCE = 1_000_000_000L;
    private static final Pattern KNOWLEDGE_ID = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+");
    private final ObjectMapper json;
    private final URI authority;
    private final URI search;
    private final String index;
    private final String bearer;
    private final String apiKey;
    private final String nameserver;
    private final String topic;

    PublicationProjection(ObjectMapper json) {
        this.json = json;
        authority = local("BIZATLAS_V2_AUTHORITY_ORIGIN");
        search = local("BIZATLAS_V2_ELASTICSEARCH_ORIGIN");
        index = required("BIZATLAS_V2_SEARCH_PUBLICATION_INDEX");
        bearer = required("BIZATLAS_V2_SEARCH_PROJECTION_BEARER");
        apiKey = required("BIZATLAS_V2_SEARCH_PROJECTION_API_KEY");
        nameserver = required("BIZATLAS_V2_ROCKETMQ_NAMESERVER");
        topic = System.getenv().getOrDefault("BIZATLAS_V2_GOVERNANCE_TOPIC", TOPIC);
        if (!index.matches("bizatlas-v2-knowledge-sandbox-[a-z0-9-]{1,24}")
                || !apiKey.matches("[A-Za-z0-9+/=]{1,512}") || !nameserver.matches("127\\.0\\.0\\.1:[0-9]{1,5}")
                || !topic.matches(TOPIC + "(_[a-z0-9]{1,20})?")) {
            throw new IllegalArgumentException("知识发布投影需配置隔离索引、专用密钥和回环消息服务");
        }
    }

    /** 发布与撤回使用各自的消费组及确认位置。 */
    int consume(Operation operation) throws Exception {
        var namespace = index.substring("bizatlas-v2-knowledge-sandbox-".length()).replace('-', '_');
        var consumer = new DefaultLitePullConsumer(operation.group + namespace);
        consumer.setNamesrvAddr(nameserver);
        consumer.setVipChannelEnabled(false);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.setAutoCommit(false);
        consumer.setPullBatchSize(4);
        consumer.subscribe(topic, operation.type);
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            consumer.start();
            var messages = consumer.poll(5000);
            for (var raw : messages) {
                var event = decode(raw, operation);
                if (operation == Operation.PUBLISH) {
                    publish(client, event);
                } else if (event.originSequence() >= FIRST_ONLINE_SEQUENCE) {
                    withdraw(client, event);
                }
            }
            consumer.commitSync();
            return messages.size();
        } finally {
            consumer.shutdown();
        }
    }

    private Event decode(MessageExt message, Operation operation) {
        if (message.getBody() == null || message.getBody().length > MAX_EVENT_BYTES || !operation.type.equals(message.getTags())) {
            throw new IllegalArgumentException("发布事件类型或大小无效");
        }
        var input = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(message.getBody());
        if (input == null || !input.isObject() || input.size() != 7 || !integer(input, "version")
                || !integer(input, "originSequence") || !integer(input, "policyEpoch")) {
            throw new IllegalArgumentException("发布事件字段无效");
        }
        var event = json.treeToValue(input, Event.class);
        if (!operation.type.equals(event.type()) || !"reference".equals(event.workspace())
                || event.eventId() == null || !event.eventId().equals(message.getKeys())
                || !UUID.fromString(event.eventId()).toString().equals(event.eventId())
                || event.knowledgeId() == null || event.knowledgeId().length() > 191 || !KNOWLEDGE_ID.matcher(event.knowledgeId()).matches()
                || event.version() < 1 || event.version() > MAX_REVISION || event.originSequence() < 1
                || operation == Operation.PUBLISH && event.originSequence() < FIRST_ONLINE_SEQUENCE
                || event.originSequence() > MAX_REVISION || event.policyEpoch() < 1) {
            throw new IllegalArgumentException("发布事件的精确引用无效");
        }
        return event;
    }

    private void publish(HttpClient client, Event event) throws IOException, InterruptedException {
        try {
            save(client, event, fetch(client, event));
        } catch (HttpFailure unavailable) {
            if (unavailable.status != 404 || !settledByWithdrawal(client, event)) {
                throw unavailable;
            }
        }
    }

    private static boolean integer(JsonNode input, String field) {
        var value = input.path(field);
        return value.isIntegralNumber() && value.canConvertToLong();
    }

    private Document fetch(HttpClient client, Event event) throws IOException, InterruptedException {
        var receipt = proof(client, event, "search-documents");
        var doc = receipt.path("document");
        var sha = doc.path("inputSha256").asString("");
        if (!sha.matches("[a-f0-9]{64}") || !doc.path("title").isTextual()
                || !doc.path("indexedText").isTextual() || !doc.path("truncated").isBoolean()) {
            throw new IOException("权威文本与发布事件的精确引用不一致");
        }
        return new Document(event.workspace(), event.originSequence(), event.knowledgeId(), event.version(), event.eventId(),
                event.policyEpoch(), sha, doc.path("title").asText(), doc.path("indexedText").asText(), doc.path("truncated").asBoolean());
    }

    private JsonNode proof(HttpClient client, Event event, String resource) throws IOException, InterruptedException {
        var uri = authority.resolve("/api/v2/knowledge/reference/releases/" + event.originSequence()
                + "/" + resource + "/" + event.knowledgeId() + "/" + event.version());
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(6)).header("Authorization", "Bearer " + bearer).GET().build();
        var receipt = read(client.send(request, HttpResponse.BodyHandlers.ofInputStream()), 200);
        var ref = receipt.path("reference");
        if (ref.path("sequence").asLong() != event.originSequence() || ref.path("version").asLong() != event.version()
                || !event.knowledgeId().equals(ref.path("knowledgeId").asString(""))
                || receipt.path("policyEpoch").asLong() < event.policyEpoch()) {
            throw new IOException("权威回执与事件的精确引用不一致");
        }
        return receipt;
    }

    private void save(HttpClient client, Event event, Document doc) throws IOException, InterruptedException {
        String id = event.documentId();
        byte[] source = json.writeValueAsBytes(doc);
        var request = elastic("/_create/" + id).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(source)).build();
        var result = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = result.body()) {
            if (result.statusCode() == 201) {
                return;
            }
            if (result.statusCode() != 409) {
                throw new IOException("Elasticsearch 未能安装已发布的搜索投影");
            }
        }
        var existing = read(client.send(elastic("/_doc/" + id).GET().build(), HttpResponse.BodyHandlers.ofInputStream()), 200);
        if (!json.readTree(source).equals(existing.path("_source")) && !isTombstone(existing.path("_source"), event)) {
            throw new IOException("同一精确发布版本已有不同搜索投影");
        }
    }

    private boolean settledByWithdrawal(HttpClient client, Event event) throws IOException, InterruptedException {
        var existing = current(client, event);
        return existing != null && isTombstone(existing.path("_source"), event);
    }

    /** 用权威撤回回执和 ES CAS 移除派生正文，留下阻止迟到发布的精确墓碑。 */
    private void withdraw(HttpClient client, Event event) throws IOException, InterruptedException {
        proof(client, event, "withdrawals");
        var marker = new Tombstone(event.workspace(), event.originSequence(), event.knowledgeId(), event.version(),
                event.eventId(), event.policyEpoch(), WITHDRAWN);
        byte[] source = json.writeValueAsBytes(marker);
        for (int attempt = 0; attempt < WRITE_ATTEMPTS; attempt++) {
            var existing = current(client, event);
            JsonNode prior = existing == null ? null : existing.path("_source");
            if (prior != null && isTombstone(prior, event)) {
                return;
            }
            if (prior != null && (!sameReference(prior, event) || prior.path("policyEpoch").asLong() >= event.policyEpoch())) {
                throw new IOException("撤回与已安装的索引版本冲突");
            }
            String suffix = existing == null ? "/_create/" + event.documentId()
                    : "/_doc/" + event.documentId() + "?if_seq_no=" + existing.path("_seq_no").asLong()
                        + "&if_primary_term=" + existing.path("_primary_term").asLong();
            var update = elastic(suffix).header("Content-Type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(source)).build();
            int status = client.send(update, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status == 200 || status == 201) {
                return;
            }
            if (status != 409) {
                throw new IOException("Elasticsearch 未确认撤回投影");
            }
        }
        throw new IOException("撤回索引并发更新超出重试次数");
    }

    private JsonNode current(HttpClient client, Event event) throws IOException, InterruptedException {
        var response = client.send(elastic("/_doc/" + event.documentId()).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        try {
            return read(response, 200);
        } catch (HttpFailure unavailable) {
            if (unavailable.status == 404) {
                return null;
            }
            throw unavailable;
        }
    }

    private static boolean isTombstone(JsonNode source, Event event) {
        return WITHDRAWN.equals(source.path("state").asString("")) && sameReference(source, event)
                && (source.path("policyEpoch").asLong() > event.policyEpoch()
                    || source.path("policyEpoch").asLong() == event.policyEpoch() && event.eventId().equals(source.path("eventId").asString("")));
    }

    private static boolean sameReference(JsonNode source, Event event) {
        return event.knowledgeId().equals(source.path("knowledgeId").asString(""))
                && event.workspace().equals(source.path("workspace").asString(""))
                && event.version() == source.path("version").asLong() && event.originSequence() == source.path("sequence").asLong();
    }

    private HttpRequest.Builder elastic(String path) {
        return HttpRequest.newBuilder(search.resolve("/" + index + path)).timeout(Duration.ofSeconds(5))
                .header("Authorization", "ApiKey " + apiKey);
    }

    private JsonNode read(HttpResponse<java.io.InputStream> response, int expected) throws IOException {
        try (var body = response.body()) {
            if (response.statusCode() != expected) {
                throw new HttpFailure(response.statusCode());
            }
            byte[] bytes = body.readNBytes(MAX_DOCUMENT_BYTES + 1);
            if (bytes.length > MAX_DOCUMENT_BYTES) {
                throw new IOException("发布投影回执超出读取预算");
            }
            return json.readTree(bytes);
        }
    }

    private static URI local(String key) {
        var origin = URI.create(required(key));
        if (!SearchEndpoint.isAllowed(origin) || !"127.0.0.1".equals(origin.getHost()) || origin.getPort() < 1) {
            throw new IllegalArgumentException("发布投影依赖仅接受明确的回环地址");
        }
        return origin;
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("缺少发布投影配置 " + key);
        }
        return value;
    }

    enum Operation {
        PUBLISH("KnowledgeVersionPublished.v1", "bizatlas_v2_search_release_"),
        WITHDRAW("KnowledgeVersionWithdrawn.v1", "bizatlas_v2_search_withdrawal_");

        final String type;
        final String group;

        Operation(String type, String group) {
            this.type = type;
            this.group = group;
        }
    }

    static final class HttpFailure extends IOException {
        final int status;

        HttpFailure(int status) {
            super("发布投影依赖未返回已授权的精确回执 HTTP " + status);
            this.status = status;
        }
    }

    record Event(String eventId, String type, String workspace, String knowledgeId, long version, long originSequence, long policyEpoch) {
        String documentId() { return originSequence + "~" + knowledgeId + "~" + version; }
    }
    record Document(String workspace, long sequence, String knowledgeId, long version, String eventId, long policyEpoch,
                    String inputSha256, String title, String indexedText, boolean truncated) {}
    record Tombstone(String workspace, long sequence, String knowledgeId, long version, String eventId, long policyEpoch, String state) {}
}
