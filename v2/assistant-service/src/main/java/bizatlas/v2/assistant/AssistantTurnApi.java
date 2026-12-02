package bizatlas.v2.assistant;

import java.io.IOException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import bizatlas.v2.assistant.history.AssistantHistoryApi;
import bizatlas.v2.assistant.history.AssistantHistoryReads;
import bizatlas.v2.assistant.history.AssistantTurnWrites;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

/** 生成和会话的数据库事务独立，持久化成功前始终由原执行权校验。 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "bizatlas.assistant.history", name = {"enabled", "write-enabled"}, havingValue = "true")
class AssistantTurnApi {
    static final String PATH = AssistantHistoryApi.DETAILS + "/turns/{turnId}";
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(AssistantTurnApi.class);
    private final AssistantTurnWrites turns;
    private final ObjectMapper json;
    private final Semaphore available;
    private final MeterRegistry meters;

    AssistantTurnApi(AssistantTurnWrites turns, ObjectMapper json, Semaphore available, MeterRegistry meters) {
        this.turns = turns;
        this.json = json;
        this.available = available;
        this.meters = meters;
    }

    /** 同一会话 UUID 和回合 UUID 可以重放成功回执，失败执行权可恢复。 */
    @PutMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> write(@AuthenticationPrincipal Jwt user, @PathVariable String sessionId, @PathVariable String turnId,
            HttpServletRequest request) {
        AssistantHistoryApi.requireSessionId(sessionId);
        AssistantHistoryApi.requireSessionId(turnId);
        Command command;
        try {
            command = command(request);
        } catch (IllegalArgumentException | JacksonException | IOException invalid) {
            return AssistantReadApi.problem(HttpStatus.BAD_REQUEST, "ASSISTANT_QUESTION_INVALID");
        }
        String token = user.getTokenValue();
        try {
            var pending = turns.reserve(sessionId, turnId, command.sequence(), command.question(), command.followUp(), token);
            if (pending.saved()) {
                return success(turns.replay(pending, token));
            }
            return generated(pending, command, token);
        } catch (AssistantHistoryReads.Rejected rejected) {
            var status = HttpStatus.valueOf(rejected.statusCode());
            String code = switch (status) {
                case CONFLICT -> "ASSISTANT_TURN_CONFLICT";
                case FORBIDDEN -> "ASSISTANT_EVIDENCE_FORBIDDEN";
                case NOT_FOUND -> "ASSISTANT_SESSION_MISSING";
                default -> "ASSISTANT_UNAVAILABLE";
            };
            return AssistantReadApi.problem(status, code);
        } catch (GraphExplanation.SourceChanged changed) {
            return AssistantReadApi.problem(HttpStatus.CONFLICT, "ASSISTANT_SOURCE_CHANGED");
        } catch (ReferenceAnswer.EvidenceUnavailable dependency) {
            if (dependency.status == 401 || dependency.status == 403) {
                return AssistantReadApi.problem(HttpStatus.FORBIDDEN, "ASSISTANT_EVIDENCE_FORBIDDEN");
            }
            if (dependency.status == 404) {
                return AssistantReadApi.problem(HttpStatus.NOT_FOUND, "ASSISTANT_EVIDENCE_MISSING");
            }
            return AssistantReadApi.problem(HttpStatus.SERVICE_UNAVAILABLE, "ASSISTANT_UNAVAILABLE");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return AssistantReadApi.problem(HttpStatus.SERVICE_UNAVAILABLE, "ASSISTANT_UNAVAILABLE");
        } catch (Exception unavailable) {
            return AssistantReadApi.problem(HttpStatus.SERVICE_UNAVAILABLE, "ASSISTANT_UNAVAILABLE");
        }
    }

    private ResponseEntity<?> generated(AssistantTurnWrites.Reservation pending, Command command, String token) throws Exception {
        boolean acquired = available.tryAcquire();
        boolean completed = false;
        try {
            if (!acquired) {
                return AssistantReadApi.problem(HttpStatus.TOO_MANY_REQUESTS, "ASSISTANT_BUSY");
            }
            turns.verifyOwner(pending, token);
            long start = System.nanoTime();
            var result = ReferenceAnswer.answer(command.sequence(), command.question(), token, pending.previousQuestions(), stage -> {});
            if (result.model() != null) {
                AssistantReadApi.recordUsage(meters, result.model());
            }
            var stored = turns.complete(pending, command.question(), json.valueToTree(result),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), token);
            completed = true;
            return success(stored);
        } finally {
            if (acquired) {
                available.release();
            }
            if (!completed) {
                try {
                    turns.fail(pending);
                } catch (RuntimeException cleanup) {
                    LOG.warn("会话回合执行权暂未关闭，后续可按到期时间恢复");
                }
            }
        }
    }

    private Command command(HttpServletRequest request) throws IOException {
        try (var body = request.getInputStream()) {
            var input = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(ReferenceAssistant.boundedUtf8(body, 4096));
            if (input == null || !input.isObject() || input.size() != (input.has("followUp") ? 3 : 2)
                    || !input.path("sequence").isIntegralNumber() || !input.path("question").isTextual()
                    || input.has("followUp") && !input.path("followUp").isBoolean()) {
                throw new IllegalArgumentException();
            }
            String sequence = input.path("sequence").asText();
            String question = ReferenceAssistant.question(input.path("question").asText());
            if (!ReferenceAssistant.validExactNumber(sequence) || question.length() > ReferenceAnswer.MAX_QUERY_LENGTH) {
                throw new IllegalArgumentException();
            }
            return new Command(Long.parseLong(sequence), question, input.path("followUp").asBoolean(false));
        }
    }

    private static ResponseEntity<AssistantHistoryReads.Turn> success(AssistantHistoryReads.Turn receipt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(receipt);
    }

    private record Command(long sequence, String question, boolean followUp) {}
}
