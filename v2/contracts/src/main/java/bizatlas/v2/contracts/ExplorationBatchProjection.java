package bizatlas.v2.contracts;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.contract.error.ValidationException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 从权威领取冻结投影输入，消费副作用和持久回执成功后才推进队列。 */
public final class ExplorationBatchProjection {
    /** 原生素材的权威内容地址随既有图片回执的响应头返回。 */
    public static final String MEDIA_CONTENT_SHA256 = "BizAtlas-Media-Sha256";
    public static final String ENABLED = "BIZATLAS_V2_EXPLORATION_BATCH_PROJECTION_ENABLED";
    public static final String SCOPE = "knowledge.projection.read";
    public static final String ROOT = "/internal/v2/knowledge/exploration-batches/events/";
    public static final String EVENT_SHA_HEADER = "Batch-Event-Sha256";
    private static final String INPUT_SHA = "Batch-Input-Sha256";
    private static final String INPUT_COUNT = "Batch-Input-Count";
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(12);
    private static final String FILTER = Stream.of(EventSchema.BATCH_PREPARED, EventSchema.BATCH_PUBLISHED, EventSchema.BATCH_WITHDRAWN)
            .map(EventSchema::type).collect(Collectors.joining(" || "));

    private final ObjectMapper json;
    private final URI authority;
    private final GovernanceAccessToken.Source identity;
    private final Kind kind;

    public ExplorationBatchProjection(ObjectMapper json, URI authority, GovernanceAccessToken.Source identity, Kind kind) {
        if (!"http".equals(authority.getScheme()) || !"127.0.0.1".equals(authority.getHost()) || authority.getPort() < 1
                || authority.getRawUserInfo() != null || authority.getQuery() != null || authority.getFragment() != null
                || !(authority.getPath().isEmpty() || "/".equals(authority.getPath()))) {
            throw new ValidationException(MessageErrorCode.BATCH_PROJECTION_CONFIGURATION);
        }
        this.json = json;
        this.authority = authority;
        this.identity = identity;
        this.kind = kind;
    }

    /** 批次消费者复用已有工作线程的退出、退避和 Broker 确认语义。 */
    public GovernanceWorker worker(String nameserver, String topic, Runnable failure, Apply projection,
                                   Consumer<GovernanceBatchConsumer.BatchReceipt> confirmed) {
        if (!GovernanceChannel.allowed(nameserver, topic)) {
            throw new ValidationException(MessageErrorCode.BATCH_PROJECTION_CONFIGURATION);
        }
        return new GovernanceWorker(kind.code() + "-exploration-batch", failure,
                running -> follow(nameserver, topic, running, projection, confirmed));
    }

    /** 一个服务消费全部批次阶段。任一条未完成时由工作线程按原位点重新连接。 */
    public void follow(String nameserver, String topic, BooleanSupplier running, Apply projection,
                       Consumer<GovernanceBatchConsumer.BatchReceipt> confirmed) throws Exception {
        if (!GovernanceChannel.allowed(nameserver, topic)) {
            throw new ValidationException(MessageErrorCode.BATCH_PROJECTION_CONFIGURATION);
        }
        var consumer = GovernanceBatchConsumer.consumer(GovernanceChannel.batchGroup(kind.code(), topic), nameserver);
        consumer.subscribe(topic, FILTER);
        try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            GovernanceBatchConsumer.follow(consumer, running,
                    raw -> consume(http, ExplorationBatchEvent.decode(json, raw), projection), confirmed);
        } finally {
            consumer.shutdown();
        }
    }

    /** 恢复时可重复领取相同输入。本地效果由投影按批次身份幂等完成。 */
    void consume(HttpClient http, ExplorationBatchEvent event, Apply projection) throws Exception {
        var path = ROOT + event.eventId() + "/inputs/" + kind.code();
        var source = http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        String digest;
        int count;
        JsonNode rows;
        try (var body = source.body()) {
            if (source.statusCode() == 410) return;
            if (source.statusCode() != 200) throw new InfrastructureException(MessageErrorCode.BATCH_INPUT_UNAVAILABLE);
            if (!event.identitySha256().equals(source.headers().firstValue(EVENT_SHA_HEADER).orElse(""))) {
                throw new ValidationException(MessageErrorCode.BATCH_IDENTITY_MISMATCH);
            }
            digest = source.headers().firstValue(INPUT_SHA).orElse("");
            String size = source.headers().firstValue(INPUT_COUNT).orElse("");
            var bytes = body.readNBytes(kind.maxBytes + 1);
            if (!digest.matches("[a-f0-9]{64}") || !size.matches("0|[1-9][0-9]{0,5}")
                    || bytes.length > kind.maxBytes || !Objects.equals(digest, sha256(bytes))) {
                throw invalidInput();
            }
            count = Integer.parseInt(size);
            rows = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(bytes);
            if (rows == null || !rows.isArray() || rows.size() != count || count > kind.maxRows) throw invalidInput();
        }
        projection.apply(event, new Input(digest, rows));
        var reply = http.send(request(path + "/receipt").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(new Receipt(event, digest, count))))
                .build(), HttpResponse.BodyHandlers.discarding());
        int status = reply.statusCode();
        if (status != 200 && status != 204 && status != 410) {
            throw new InfrastructureException(MessageErrorCode.BATCH_RECEIPT_REJECTED);
        }
    }

    private HttpRequest.Builder request(String path) throws IOException, InterruptedException {
        return HttpRequest.newBuilder(authority.resolve(path)).timeout(HTTP_TIMEOUT)
                .header("Authorization", "Bearer " + identity.bearer());
    }

    private static InfrastructureException invalidInput() {
        return new InfrastructureException(MessageErrorCode.BATCH_INPUT_MISMATCH);
    }

    private static String sha256(byte[] payload) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
    }

    /** 组件编解码和输入预算随固定的认证路径注册。 */
    public enum Kind {
        SEARCH("search", 40 * 1024 * 1024, 25_000),
        GRAPH("graph", 24 * 1024 * 1024, 25_000),
        CATALOG("catalog", 8 * 1024 * 1024, 1),
        MEDIA("media", 2 * 1024 * 1024, 1_000);

        private final String code;
        private final int maxBytes;
        private final int maxRows;

        Kind(String code, int maxBytes, int maxRows) {
            this.code = code;
            this.maxBytes = maxBytes;
            this.maxRows = maxRows;
        }

        public String code() { return code; }
    }

    /** 已根据权威响应原始字节核对的数组及其摘要。 */
    public record Input(String sha256, JsonNode rows) {}

    /** 方法正常结束表示本服务真实安装或核验了该阶段的效果。 */
    @FunctionalInterface
    public interface Apply {
        void apply(ExplorationBatchEvent event, Input input) throws Exception;
    }

    private record Receipt(ExplorationBatchEvent event, String sha256, int count) {}
}
