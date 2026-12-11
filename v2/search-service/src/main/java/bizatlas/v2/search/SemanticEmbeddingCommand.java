package bizatlas.v2.search;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import tools.jackson.databind.ObjectMapper;

/** 向量重建使用相同的批准、额度和供应商适配器，行式回执只返回索引所需向量。 */
final class SemanticEmbeddingCommand {
    static final String NAME = "embed-search-documents";
    static final String QUERY_NAME = "embed-search-queries";
    private static final Pattern QUERY_ID = Pattern.compile("[A-Za-z0-9-]{1,80}");
    private static final String ENV = "BIZATLAS_V2_SEARCH_SEMANTIC_";
    private static final Duration MAINTENANCE_TIMEOUT = Duration.ofSeconds(6);

    private SemanticEmbeddingCommand() {}

    static void run(Map<String, String> env) throws IOException, InterruptedException {
        run(env, EmbeddingGrant.Purpose.DOCUMENT, "BUILD_ENABLED");
    }

    /** 隔离评测查询沿用出站摘要及独立额度，不接收知识内容装载定位。 */
    static void query(Map<String, String> env) throws IOException, InterruptedException {
        run(env, EmbeddingGrant.Purpose.QUERY, "QUERY_EVALUATION_ENABLED");
    }

    private static void run(Map<String, String> env, EmbeddingGrant.Purpose purpose, String enable)
            throws IOException, InterruptedException {
        if (!"true".equals(env.get(ENV + enable))) throw unavailable();
        var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        var json = new ObjectMapper();
        var profile = new SemanticEmbeddingProfile(URI.create(env.getOrDefault(ENV + "ORIGIN", "https://api.openai.com")),
                env.getOrDefault(ENV + "MODEL", "text-embedding-3-small"), env.getOrDefault(ENV + "REVISION", ""),
                Integer.parseInt(env.getOrDefault(ENV + "DIMENSIONS", "1536")),
                env.getOrDefault(ENV + "CHUNKING", SemanticEmbeddingProfile.CHUNKING));
        var approval = Path.of(env.getOrDefault(ENV + "APPROVAL", ""));
        var ledger = Path.of(env.getOrDefault(ENV + "LEDGER", ""));
        // 查询评测须显式指定私有账本，避免缺少配置时把费用写进启动目录。
        if (purpose == EmbeddingGrant.Purpose.QUERY && (!approval.isAbsolute() || !ledger.isAbsolute())) throw unavailable();
        var grant = new EmbeddingGrant(approval, ledger, Clock.systemUTC(), json);
        var registry = new SimpleMeterRegistry();
        // 标准输出只承载行协议，及时刷新后外层才可确认向量并继续派发。
        try (var output = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(FileDescriptor.out), StandardCharsets.UTF_8))) {
            var embedding = new OpenAiSearchEmbedding(json, profile, grant, registry,
                    env.getOrDefault("BIZATLAS_V2_SEARCH_OPENAI_API_KEY", ""), MAINTENANCE_TIMEOUT);
            for (String line; (line = input.readLine()) != null;) {
                if (line.length() > 16 * 1024) throw unavailable();
                var request = json.readTree(line);
                if (request == null || !request.isObject()) throw unavailable();
                long sequence = request.path("sequence").asLong(0);
                String locator = request.path("locator").asString("");
                String text = request.path("text").asString("");
                var reservations = request.path("minimumReservations");
                boolean query = purpose == EmbeddingGrant.Purpose.QUERY;
                var id = request.path("id").asString("");
                if (sequence < 1 || text.isBlank()
                        || (query ? !locator.isEmpty() || !QUERY_ID.matcher(id).matches() : locator.isBlank())
                        || !reservations.isIntegralNumber() || !reservations.canConvertToInt()) throw unavailable();
                var fence = new EmbeddingGrant.BuildFence(request.path("approvalSha256").asString(""), reservations.asInt());
                long started = System.nanoTime();
                var result = embedding.result(purpose, sequence, locator, text, fence);
                var vector = result.getResult().getOutput();
                int inputTokens = result.getMetadata().getUsage().getPromptTokens();
                var receipt = query
                        ? Map.of("id", id, "sequence", sequence, "querySha256", SemanticEmbeddingProfile.sha256(text),
                                "profileSha256", profile.digest(), "vector", vector, "inputTokens", inputTokens,
                                "providerMillis", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started))
                        : Map.of("profileSha256", profile.digest(), "vector", vector, "inputTokens", inputTokens);
                output.write(json.writeValueAsString(receipt));
                output.newLine();
                output.flush();
            }
        } finally {
            registry.close();
        }
    }

    private static IOException unavailable() {
        return new IOException(SearchErrorCode.SEMANTIC_UNAVAILABLE.message());
    }
}
