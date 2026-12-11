package bizatlas.v2.search;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import tools.jackson.databind.ObjectMapper;

/** 向量重建使用相同的批准、额度和供应商适配器，行式回执只返回索引所需向量。 */
final class SemanticEmbeddingCommand {
    static final String NAME = "embed-search-documents";
    private static final String ENV = "BIZATLAS_V2_SEARCH_SEMANTIC_";
    private static final Duration MAINTENANCE_TIMEOUT = Duration.ofSeconds(6);

    private SemanticEmbeddingCommand() {}

    static void run(Map<String, String> env) throws IOException, InterruptedException {
        if (!"true".equals(env.get(ENV + "BUILD_ENABLED"))) throw unavailable();
        var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        var json = new ObjectMapper();
        var profile = new SemanticEmbeddingProfile(URI.create(env.getOrDefault(ENV + "ORIGIN", "https://api.openai.com")),
                env.getOrDefault(ENV + "MODEL", "text-embedding-3-small"), env.getOrDefault(ENV + "REVISION", ""),
                Integer.parseInt(env.getOrDefault(ENV + "DIMENSIONS", "1536")),
                env.getOrDefault(ENV + "CHUNKING", SemanticEmbeddingProfile.CHUNKING));
        var grant = new EmbeddingGrant(Path.of(env.getOrDefault(ENV + "APPROVAL", "")),
                Path.of(env.getOrDefault(ENV + "LEDGER", "")), Clock.systemUTC(), json);
        var registry = new SimpleMeterRegistry();
        try {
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
                if (sequence < 1 || locator.isBlank() || text.isBlank()
                        || !reservations.isIntegralNumber() || !reservations.canConvertToInt()) throw unavailable();
                var fence = new EmbeddingGrant.BuildFence(request.path("approvalSha256").asString(""), reservations.asInt());
                var result = embedding.result(EmbeddingGrant.Purpose.DOCUMENT, sequence, locator, text, fence);
                System.out.println(json.writeValueAsString(Map.of("profileSha256", profile.digest(), "vector",
                        result.getResult().getOutput(), "inputTokens", result.getMetadata().getUsage().getPromptTokens())));
            }
        } finally {
            registry.close();
        }
    }

    private static IOException unavailable() {
        return new IOException(SearchErrorCode.SEMANTIC_UNAVAILABLE.message());
    }
}
