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
    private static final String PUBLISHED = "KnowledgeVersionPublished.v1";
    private static final int MAX_EVENT_BYTES = 4096;
    private static final int MAX_DOCUMENT_BYTES = 512 * 1024;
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

    PublicationProjection(ObjectMapper json) {
        this.json = json;
        authority = local("BIZATLAS_V2_AUTHORITY_ORIGIN");
        search = local("BIZATLAS_V2_ELASTICSEARCH_ORIGIN");
        index = required("BIZATLAS_V2_SEARCH_PUBLICATION_INDEX");
        bearer = required("BIZATLAS_V2_SEARCH_PROJECTION_BEARER");
        apiKey = required("BIZATLAS_V2_SEARCH_PROJECTION_API_KEY");
        nameserver = required("BIZATLAS_V2_ROCKETMQ_NAMESERVER");
        if (!index.matches("bizatlas-v2-knowledge-sandbox-[a-z0-9-]{1,24}")
                || !apiKey.matches("[A-Za-z0-9+/=]{1,512}") || !nameserver.matches("127\\.0\\.0\\.1:[0-9]{1,5}")) {
            throw new IllegalArgumentException("知识发布投影需配置隔离索引、专用密钥和回环消息服务");
        }
    }

    /** 外部写成功或同一精确载荷已存在后，才确认消费批次。 */
    int consume() throws Exception {
        var namespace = index.substring("bizatlas-v2-knowledge-sandbox-".length()).replace('-', '_');
        var consumer = new DefaultLitePullConsumer("bizatlas_v2_search_release_" + namespace);
        consumer.setNamesrvAddr(nameserver);
        consumer.setVipChannelEnabled(false);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.setAutoCommit(false);
        consumer.setPullBatchSize(4);
        consumer.subscribe(TOPIC, PUBLISHED);
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            consumer.start();
            var messages = consumer.poll(5000);
            for (var raw : messages) {
                var event = decode(raw);
                save(client, event, fetch(client, event));
            }
            consumer.commitSync();
            return messages.size();
        } finally {
            consumer.shutdown();
        }
    }

    private Event decode(MessageExt message) {
        if (message.getBody() == null || message.getBody().length > MAX_EVENT_BYTES || !PUBLISHED.equals(message.getTags())) {
            throw new IllegalArgumentException("发布事件类型或大小无效");
        }
        var input = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(message.getBody());
        if (input == null || !input.isObject() || input.size() != 7 || !integer(input, "version")
                || !integer(input, "originSequence") || !integer(input, "policyEpoch")) {
            throw new IllegalArgumentException("发布事件字段无效");
        }
        var event = json.treeToValue(input, Event.class);
        if (!PUBLISHED.equals(event.type()) || !"reference".equals(event.workspace())
                || event.eventId() == null || !event.eventId().equals(message.getKeys())
                || !UUID.fromString(event.eventId()).toString().equals(event.eventId())
                || event.knowledgeId() == null || event.knowledgeId().length() > 191 || !KNOWLEDGE_ID.matcher(event.knowledgeId()).matches()
                || event.version() < 1 || event.version() > MAX_REVISION || event.originSequence() < FIRST_ONLINE_SEQUENCE
                || event.originSequence() > MAX_REVISION || event.policyEpoch() < 1) {
            throw new IllegalArgumentException("发布事件的精确引用无效");
        }
        return event;
    }

    private static boolean integer(JsonNode input, String field) {
        var value = input.path(field);
        return value.isIntegralNumber() && value.canConvertToLong();
    }

    private Document fetch(HttpClient client, Event event) throws IOException, InterruptedException {
        var uri = authority.resolve("/api/v2/knowledge/reference/releases/" + event.originSequence()
                + "/search-documents/" + event.knowledgeId() + "/" + event.version());
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(6)).header("Authorization", "Bearer " + bearer).GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        var receipt = read(response, 200);
        var ref = receipt.path("reference");
        var doc = receipt.path("document");
        var sha = doc.path("inputSha256").asString("");
        if (ref.path("sequence").asLong() != event.originSequence() || ref.path("version").asLong() != event.version()
                || !event.knowledgeId().equals(ref.path("knowledgeId").asString("")) || !sha.matches("[a-f0-9]{64}")
                || receipt.path("policyEpoch").asLong() < event.policyEpoch() || !doc.path("title").isTextual()
                || !doc.path("indexedText").isTextual() || !doc.path("truncated").isBoolean()) {
            throw new IOException("权威文本与发布事件的精确引用不一致");
        }
        return new Document(event.workspace(), event.originSequence(), event.knowledgeId(), event.version(), event.eventId(),
                event.policyEpoch(), sha, doc.path("title").asText(), doc.path("indexedText").asText(), doc.path("truncated").asBoolean());
    }

    private void save(HttpClient client, Event event, Document doc) throws IOException, InterruptedException {
        String id = event.originSequence() + "~" + event.knowledgeId() + "~" + event.version();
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
        if (!json.readTree(source).equals(existing.path("_source"))) {
            throw new IOException("同一精确发布版本已有不同搜索投影");
        }
    }

    private HttpRequest.Builder elastic(String path) {
        return HttpRequest.newBuilder(search.resolve("/" + index + path)).timeout(Duration.ofSeconds(5))
                .header("Authorization", "ApiKey " + apiKey);
    }

    private JsonNode read(HttpResponse<java.io.InputStream> response, int expected) throws IOException {
        try (var body = response.body()) {
            if (response.statusCode() != expected) {
                throw new IOException("发布投影依赖未返回已授权的精确回执 HTTP " + response.statusCode());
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

    record Event(String eventId, String type, String workspace, String knowledgeId, long version, long originSequence, long policyEpoch) {}
    record Document(String workspace, long sequence, String knowledgeId, long version, String eventId, long policyEpoch,
                    String inputSha256, String title, String indexedText, boolean truncated) {}
}
