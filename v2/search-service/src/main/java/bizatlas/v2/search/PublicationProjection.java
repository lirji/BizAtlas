package bizatlas.v2.search;

import bizatlas.contract.error.ValidationException;

import bizatlas.contract.error.InfrastructureException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.apache.rocketmq.common.message.MessageExt;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import bizatlas.v2.contracts.GovernanceAccessToken;
import bizatlas.v2.contracts.GovernanceBatchConsumer;
import bizatlas.v2.contracts.GovernanceChannel;
import bizatlas.v2.contracts.GovernanceDeadLetter;

/** 已发布卡片按精确事件回读权威后才建立可重建的搜索投影。 */
final class PublicationProjection {
    private static final String ISOLATED_INDEX_PREFIX = "bizatlas-v2-knowledge-sandbox-";
    private static final String DAILY_INDEX = "bizatlas-v2-knowledge-daily";
    private static final String WITHDRAWN = "WITHDRAWN";
    private static final int MAX_DOCUMENT_BYTES = 512 * 1024;
    private static final int WRITE_ATTEMPTS = 3;
    private final ObjectMapper json;
    private final URI authority;
    private final URI search;
    private final String index;
    private final GovernanceAccessToken.Source identity;
    private final String apiKey;
    private final String nameserver;
    private final String topic;

    PublicationProjection(ObjectMapper json) {
        this(json, fixedBearer());
    }

    PublicationProjection(ObjectMapper json, GovernanceAccessToken.Source identity) {
        this.identity = identity;
        this.json = json;
        authority = local("BIZATLAS_V2_AUTHORITY_ORIGIN");
        search = local("BIZATLAS_V2_ELASTICSEARCH_ORIGIN");
        index = required("BIZATLAS_V2_SEARCH_PUBLICATION_INDEX");
        apiKey = required("BIZATLAS_V2_SEARCH_PROJECTION_API_KEY");
        nameserver = required(GovernanceChannel.NAMESERVER_ENV);
        topic = System.getenv().getOrDefault(GovernanceChannel.TOPIC_ENV, GovernanceChannel.TOPIC);
        if (!allowedIndex(index) || DAILY_INDEX.equals(index) != GovernanceChannel.DAILY_TOPIC.equals(topic)
                || !apiKey.matches("[A-Za-z0-9+/=]{1,512}") || !GovernanceChannel.allowed(nameserver, topic)) {
            throw new ValidationException(SearchProjectionErrorCode.CONFIGURATION_INVALID);
        }
    }

    /** 发布与撤回使用各自的消费组及确认位置。 */
    int consume(Operation operation, int polls, Consumer<GovernanceBatchConsumer.BatchReceipt> confirmed) throws Exception {
        return consume(operation, polls, null, confirmed);
    }

    /** 常驻模式始终持久化事件处理及坏消息回执，随后才确认相应位点。 */
    void follow(Operation operation, BooleanSupplier running, Consumer<GovernanceBatchConsumer.BatchReceipt> confirmed) throws Exception {
        consume(operation, 0, running, confirmed);
    }

    private int consume(Operation operation, int polls, BooleanSupplier running,
                        Consumer<GovernanceBatchConsumer.BatchReceipt> confirmed) throws Exception {
        var namespace = DAILY_INDEX.equals(index) ? GovernanceChannel.DAILY_NAMESPACE
                : index.substring(ISOLATED_INDEX_PREFIX.length());
        var group = operation.channel.nameFor(namespace);
        var consumer = GovernanceBatchConsumer.consumer(group, nameserver);
        var schema = operation.channel.schema();
        consumer.subscribe(topic, schema.type());
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            boolean continuous = running != null;
            var journal = continuous || GovernanceChannel.journalEnabled()
                    ? new SearchProjectionJournal(client, json, search, index, apiKey) : null;
            var handler = GovernanceDeadLetter.isolate(group, schema, raw -> decode(raw, operation), event -> {
                if (journal != null) {
                    journal.claim(event);
                }
                if (operation == Operation.PUBLISH) {
                    publish(client, event);
                } else {
                    withdraw(client, event);
                }
                if (journal != null) {
                    journal.complete(event);
                }
            }, journal == null ? null : journal::reject);
            if (continuous) {
                GovernanceBatchConsumer.follow(consumer, running, handler, confirmed);
                return 0;
            }
            return GovernanceBatchConsumer.run(consumer, polls, handler, confirmed);
        } finally {
            consumer.shutdown();
        }
    }

    /** 正式实例使用独立的固定索引。隔离维护命令保留旧命名，仅接受已限定的索引名。 */
    static boolean allowedIndex(String index) {
        return DAILY_INDEX.equals(index) || index.matches(ISOLATED_INDEX_PREFIX + "[a-z0-9-]{1,24}");
    }

    private Event decode(MessageExt message, Operation operation) {
        var schema = operation.channel.schema();
        var input = schema.read(json, message.getBody());
        var event = json.treeToValue(input, Event.class);
        if (!schema.type().equals(message.getTags()) || !event.eventId().equals(message.getKeys())) {
            throw new ValidationException(SearchProjectionErrorCode.MESSAGE_IDENTITY_MISMATCH);
        }
        return event;
    }

    /** 正文只能由权威回执生成。索引已有精确撤回墓碑时，迟到的发布保持该失效结果。 */
    private void publish(HttpClient client, Event event) throws IOException, InterruptedException {
        try {
            save(client, event, fetch(client, event));
        } catch (HttpFailure unavailable) {
            if (unavailable.status != 404 || !settledByWithdrawal(client, event)) {
                throw unavailable;
            }
        }
    }

    private Document fetch(HttpClient client, Event event) throws IOException, InterruptedException {
        var receipt = proof(client, event, "search-documents");
        var doc = receipt.path("document");
        var sha = doc.path("inputSha256").asString("");
        if (!sha.matches("[a-f0-9]{64}") || !doc.path("title").isTextual()
                || !doc.path("indexedText").isTextual() || !doc.path("truncated").isBoolean()) {
            throw new InfrastructureException(SearchProjectionErrorCode.PUBLICATION_REFERENCE_MISMATCH);
        }
        return new Document(event.workspace(), event.originSequence(), event.knowledgeId(), event.version(), event.eventId(),
                event.policyEpoch(), sha, doc.path("title").asText(), doc.path("indexedText").asText(), doc.path("truncated").asBoolean());
    }

    private JsonNode proof(HttpClient client, Event event, String resource) throws IOException, InterruptedException {
        var uri = authority.resolve("/api/v2/knowledge/reference/releases/" + event.originSequence()
                + "/" + resource + "/" + event.knowledgeId() + "/" + event.version());
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(6)).header("Authorization", "Bearer " + identity.bearer()).GET().build();
        var receipt = read(client.send(request, HttpResponse.BodyHandlers.ofInputStream()), 200);
        var ref = receipt.path("reference");
        if (ref.path("sequence").asLong() != event.originSequence() || ref.path("version").asLong() != event.version()
                || !event.knowledgeId().equals(ref.path("knowledgeId").asString(""))
                || receipt.path("policyEpoch").asLong() < event.policyEpoch()) {
            throw new InfrastructureException(SearchProjectionErrorCode.AUTHORITY_RECEIPT_MISMATCH);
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
                throw new InfrastructureException(SearchProjectionErrorCode.INDEX_INSTALL_FAILED);
            }
        }
        var existing = read(client.send(elastic("/_doc/" + id).GET().build(), HttpResponse.BodyHandlers.ofInputStream()), 200);
        if (!json.readTree(source).equals(existing.path("_source")) && !isTombstone(existing.path("_source"), event)) {
            throw new InfrastructureException(SearchProjectionErrorCode.PUBLISHED_VERSION_CONFLICT);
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
                throw new InfrastructureException(SearchProjectionErrorCode.WITHDRAWAL_VERSION_CONFLICT);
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
                throw new InfrastructureException(SearchProjectionErrorCode.WITHDRAWAL_UNCONFIRMED);
            }
        }
        throw new InfrastructureException(SearchProjectionErrorCode.WITHDRAWAL_CAS_EXHAUSTED);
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
                throw new InfrastructureException(SearchProjectionErrorCode.RECEIPT_LIMIT_EXCEEDED);
            }
            return json.readTree(bytes);
        }
    }

    private static URI local(String key) {
        var origin = URI.create(required(key));
        if (!SearchEndpoint.isAllowed(origin) || !"127.0.0.1".equals(origin.getHost()) || origin.getPort() < 1) {
            throw new ValidationException(SearchProjectionErrorCode.UNSAFE_ENDPOINT);
        }
        return origin;
    }

    private static GovernanceAccessToken.Source fixedBearer() {
        String bearer = required("BIZATLAS_V2_SEARCH_PROJECTION_BEARER");
        return () -> bearer;
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) {
            throw new ValidationException(SearchProjectionErrorCode.MISSING_CONFIGURATION, SearchProjectionErrorCode.MISSING_CONFIGURATION.format(key));
        }
        return value;
    }

    enum Operation {
        PUBLISH(GovernanceChannel.ConsumerGroup.SEARCH_PUBLICATION),
        WITHDRAW(GovernanceChannel.ConsumerGroup.SEARCH_WITHDRAWAL);

        final GovernanceChannel.ConsumerGroup channel;

        Operation(GovernanceChannel.ConsumerGroup channel) {
            this.channel = channel;
        }
    }

    static final class HttpFailure extends InfrastructureException {
        final int status;

        HttpFailure(int status) {
            super(SearchProjectionErrorCode.DEPENDENCY_HTTP_ERROR,
                    SearchProjectionErrorCode.DEPENDENCY_HTTP_ERROR.format(status), null);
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
