package bizatlas.v2.assistant;

import java.util.concurrent.Semaphore;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 一次业务图谱解释在授权、模型调用和最终取证之间传递同一个调用者。 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AssistantReadApi {
    static final String PATH = "/api/v2/assistant/reference/graph-explanations";
    private static final int MAX_ACTIVE_EXPLANATIONS = 2;
    private final Semaphore available = new Semaphore(MAX_ACTIVE_EXPLANATIONS);
    private final MeterRegistry meters;

    AssistantReadApi(MeterRegistry meters) {
        this.meters = meters;
    }

    /** 入口限制同时使用模型的请求数，业务层二次核对引用再返回。 */
    @PostMapping(PATH)
    ResponseEntity<?> explain(@AuthenticationPrincipal Jwt caller, @RequestBody Question input) {
        String sequence = Integer.toString(input.sequence());
        try {
            GraphReference.validate(sequence, input.root(), input.target());
            ReferenceAssistant.question(input.question());
        } catch (IllegalArgumentException invalid) {
            return problem(HttpStatus.BAD_REQUEST, "ASSISTANT_QUESTION_INVALID");
        }
        if (!available.tryAcquire()) {
            return problem(HttpStatus.TOO_MANY_REQUESTS, "ASSISTANT_BUSY");
        }
        try {
            var receipt = GraphExplanation.explain(sequence, input.root(), input.target(), input.question(), caller.getTokenValue());
            var usage = receipt.model();
            meters.counter("bizatlas.assistant.tokens", "model", usage.model(), "direction", "input").increment(usage.inputTokens());
            meters.counter("bizatlas.assistant.tokens", "model", usage.model(), "direction", "output").increment(usage.outputTokens());
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(receipt);
        } catch (GraphExplanation.SourceChanged changed) {
            return problem(HttpStatus.CONFLICT, "ASSISTANT_SOURCE_CHANGED");
        } catch (GraphReference.EvidenceUnavailable dependency) {
            return switch (dependency.status) {
                case 401, 403 -> problem(HttpStatus.FORBIDDEN, "ASSISTANT_EVIDENCE_FORBIDDEN");
                case 404 -> problem(HttpStatus.NOT_FOUND, "ASSISTANT_EVIDENCE_MISSING");
                default -> problem(HttpStatus.SERVICE_UNAVAILABLE, "ASSISTANT_UNAVAILABLE");
            };
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return problem(HttpStatus.SERVICE_UNAVAILABLE, "ASSISTANT_UNAVAILABLE");
        } catch (Exception dependency) {
            return problem(HttpStatus.SERVICE_UNAVAILABLE, "ASSISTANT_UNAVAILABLE");
        } finally {
            available.release();
        }
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String code) {
        var detail = ProblemDetail.forStatus(status);
        detail.setProperty("code", code);
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(detail);
    }

    record Question(int sequence, String root, String target, String question) {}
}
