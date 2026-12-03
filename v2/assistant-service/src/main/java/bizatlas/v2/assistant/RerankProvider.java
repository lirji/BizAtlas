package bizatlas.v2.assistant;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Semaphore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 助手可选择独立重排。对网页及默认问答继续使用已经验收的召回顺序。 */
final class RerankProvider {
    static final int CANDIDATE_LIMIT = 16;
    private static final int SHORT_EXCERPT_CHARS = 80;
    private static final int SHORT_TITLE_CHARS = 64;
    private static final int CONTEXT_TOKENS = 4096;
    private static final Duration MODEL_TIMEOUT = Duration.ofSeconds(18);
    private static final Duration BATCH_TIMEOUT = Duration.ofSeconds(2);
    private static final String PROMPT = "reference-rerank-v1";
    private static final Logger LOGGER = LoggerFactory.getLogger(RerankProvider.class);
    private static final Semaphore SLOTS = new Semaphore(2);
    private static final ObjectMapper JSON = new ObjectMapper();

    private RerankProvider() {}

    static boolean enabled() {
        return Boolean.parseBoolean(System.getenv("BIZATLAS_V2_RERANK_ENABLED"));
    }

    /** 先按权威接口的批次上限取证。失败时保留原候选顺序，调用者随后重新验权。 */
    static List<String> top(String question, List<String> candidates, HttpClient client, EvidenceReader evidence, int size)
            throws InterruptedException {
        List<String> fallback = candidates.stream().limit(size).toList();
        if (!SLOTS.tryAcquire()) {
            return fallback;
        }
        long started = System.nanoTime();
        try {
            var rows = new ArrayList<Map<String, Object>>();
            for (int start = 0; start < candidates.size(); start += size) {
                for (var item : evidence.read(candidates.subList(start, Math.min(start + size, candidates.size())), BATCH_TIMEOUT)) {
                    rows.add(Map.of("position", rows.size() + 1,
                            "title", clip(item.path("title").asString(), SHORT_TITLE_CHARS),
                            "excerpt", clip(item.path("excerpt").asString(), SHORT_EXCERPT_CHARS)));
                }
            }
            String model = System.getenv().getOrDefault("BIZATLAS_V2_RERANK_MODEL", "qwen3:8b");
            String localDefault = System.getenv().getOrDefault("BIZATLAS_V2_AI_OLLAMA_ORIGIN", "http://127.0.0.1:11434");
            var origin = ReferenceAssistant.localOrigin("BIZATLAS_V2_RERANK_ORIGIN", localDefault);
            var provider = new LocalIntentModel(client, origin, JSON, model, MODEL_TIMEOUT, 64, CONTEXT_TOKENS);
            var schema = Map.of("type", "object", "required", List.of("positions"), "additionalProperties", false,
                    "properties", Map.of("positions", Map.of("type", "array", "minItems", size, "maxItems", size,
                            "items", Map.of("type", "integer", "minimum", 1, "maximum", rows.size()))));
            var completion = provider.structured(ReferenceAssistant.prompt(PROMPT),
                    JSON.writeValueAsString(Map.of("question", question, "candidates", rows, "count", size)), schema);
            var ranked = ranking(completion.json(), candidates, size);
            LOGGER.debug("参考重排结束。应用结果 {}，候选 {}，耗时毫秒 {}", ranked.isPresent(), candidates.size(),
                    Duration.ofNanos(System.nanoTime() - started).toMillis());
            return ranked.orElse(fallback);
        } catch (InterruptedException interrupted) {
            throw interrupted;
        } catch (Exception unavailable) {
            LOGGER.debug("参考重排服务不可用，继续按原召回与授权路径执行。异常类型 {}", unavailable.getClass().getSimpleName());
            return fallback;
        } finally {
            SLOTS.release();
        }
    }

    private static String clip(String value, int codePoints) {
        return value.substring(0, value.offsetByCodePoints(0, Math.min(value.codePointCount(0, value.length()), codePoints)));
    }

    static Optional<List<String>> ranking(JsonNode result, List<String> candidates, int size) {
        var positions = result.path("positions");
        if (result.size() != 1 || !positions.isArray() || positions.size() != size) {
            return Optional.empty();
        }
        var sorted = new ArrayList<String>();
        for (var item : positions) {
            int position = item.asInt(0);
            if (!item.isIntegralNumber() || !item.canConvertToInt() || position < 1 || position > candidates.size()
                    || sorted.contains(candidates.get(position - 1))) {
                return Optional.empty();
            }
            sorted.add(candidates.get(position - 1));
        }
        return Optional.of(List.copyOf(sorted));
    }

    @FunctionalInterface
    interface EvidenceReader {
        List<JsonNode> read(List<String> references, Duration timeout) throws IOException, InterruptedException;
    }
}
