package bizatlas.v2.assistant;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.core.JacksonException;

/** 业务解释与确定性计算都沿精确契约向权威端传递当前调用者。 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AssistantReadApi {
    static final String PATH = "/api/v2/assistant/reference/graph-explanations";
    static final String CALCULATE = "/api/v2/assistant/reference/releases/{sequence}/calculations/{id}/{version}";
    static final String ANSWER = "/api/v2/assistant/reference/releases/{sequence}/answers";
    static final String ANSWER_STREAM = ANSWER + "/stream";
    private static final int MAX_ACTIVE_CALCULATIONS = 4;
    private static final long STREAM_TIMEOUT_MS = 65_000;
    private final Semaphore available;
    private final Semaphore calculations = new Semaphore(MAX_ACTIVE_CALCULATIONS);
    private final ExecutorService streams = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("bizatlas-answer-stream-", 0).factory());
    private final MeterRegistry meters;

    AssistantReadApi(MeterRegistry meters, Semaphore available) {
        this.meters = meters;
        this.available = available;
    }

    /** 入口限制同时使用模型的请求数，业务层二次核对引用再返回。 */
    @PostMapping(PATH)
    ResponseEntity<?> explain(@AuthenticationPrincipal Jwt caller, @RequestBody Question input) {
        String sequence = Long.toString(input.sequence());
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
            recordUsage(receipt.model());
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

    /** 自动检索和图谱解释使用同一模型并发预算。 */
    @PostMapping(path = ANSWER, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> answer(@AuthenticationPrincipal Jwt caller, @PathVariable String sequence, HttpServletRequest request) {
        String question;
        try {
            question = query(sequence, request);
        } catch (IllegalArgumentException | IOException | JacksonException malformed) {
            return problem(HttpStatus.BAD_REQUEST, "ASSISTANT_QUESTION_INVALID");
        }
        if (!available.tryAcquire()) {
            return problem(HttpStatus.TOO_MANY_REQUESTS, "ASSISTANT_BUSY");
        }
        try {
            var receipt = ReferenceAnswer.answer(Long.parseLong(sequence), question, caller.getTokenValue());
            if (receipt.model() != null) {
                recordUsage(receipt.model());
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(receipt);
        } catch (GraphExplanation.SourceChanged changed) {
            return problem(HttpStatus.CONFLICT, "ASSISTANT_SOURCE_CHANGED");
        } catch (ReferenceAnswer.EvidenceUnavailable dependency) {
            var issue = issue(dependency.status);
            return problem(issue.status(), issue.code());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return problem(HttpStatus.SERVICE_UNAVAILABLE, "ASSISTANT_UNAVAILABLE");
        } catch (Exception unavailable) {
            return problem(HttpStatus.SERVICE_UNAVAILABLE, "ASSISTANT_UNAVAILABLE");
        } finally {
            available.release();
        }
    }

    /** 只流式交付无正文的进度，最终证据整体经过二次授权。 */
    @PostMapping(path = ANSWER_STREAM, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<SseEmitter> stream(@AuthenticationPrincipal Jwt caller, @PathVariable String sequence, HttpServletRequest request) {
        String question;
        try {
            question = query(sequence, request);
        } catch (IllegalArgumentException | IOException | JacksonException malformed) {
            throw new StreamRejected(new Issue(HttpStatus.BAD_REQUEST, "ASSISTANT_QUESTION_INVALID"));
        }
        if (!available.tryAcquire()) {
            throw new StreamRejected(new Issue(HttpStatus.TOO_MANY_REQUESTS, "ASSISTANT_BUSY"));
        }
        var stream = new AnswerStream();
        try {
            long release = Long.parseLong(sequence);
            String token = caller.getTokenValue();
            streams.execute(() -> runStream(stream, release, question, token));
        } catch (RejectedExecutionException shutdown) {
            available.release();
            throw new StreamRejected(issue(503));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Accel-Buffering", "no")
                .contentType(MediaType.TEXT_EVENT_STREAM).body(stream.emitter);
    }

    @ExceptionHandler(StreamRejected.class)
    ResponseEntity<ProblemDetail> rejectedStream(StreamRejected rejected) {
        return problem(rejected.issue.status(), rejected.issue.code());
    }

    private void runStream(AnswerStream stream, long sequence, String question, String token) {
        stream.worker.set(Thread.currentThread());
        try {
            var receipt = ReferenceAnswer.answer(sequence, question, token, stage -> stream.event("progress", stage.name()));
            if (receipt.model() != null) {
                recordUsage(receipt.model());
            }
            stream.event("answer", receipt);
        } catch (GraphExplanation.SourceChanged changed) {
            stream.failed(new Issue(HttpStatus.CONFLICT, "ASSISTANT_SOURCE_CHANGED"));
        } catch (ReferenceAnswer.EvidenceUnavailable dependency) {
            stream.failed(issue(dependency.status));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception unavailable) {
            stream.failed(issue(503));
        } finally {
            stream.worker.set(null);
            available.release();
            stream.emitter.complete();
        }
    }

    private static String query(String sequence, HttpServletRequest request) throws IOException {
        if (!ReferenceAssistant.validExactNumber(sequence)) {
            throw new IllegalArgumentException();
        }
        try (var body = request.getInputStream()) {
            return ReferenceAnswer.readQuestion(body);
        }
    }

    /** 在独立并发预算中运行已登记的公式，可在模型停用时计算。 */
    @PostMapping(path = CALCULATE, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> calculate(@AuthenticationPrincipal Jwt caller, @PathVariable String sequence, @PathVariable String id,
                                @PathVariable String version, HttpServletRequest request) {
        if (!calculations.tryAcquire()) {
            return problem(HttpStatus.TOO_MANY_REQUESTS, "ASSISTANT_CALCULATION_BUSY");
        }
        try {
            ReferenceFormula.Command command;
            try (var body = request.getInputStream()) {
                command = ReferenceFormula.readCommand(body);
            } catch (JacksonException | IOException malformed) {
                return problem(HttpStatus.BAD_REQUEST, "ASSISTANT_CALCULATION_INVALID");
            }
            var receipt = ReferenceFormula.compute(sequence, id, version, command.label(), command.facts(), caller.getTokenValue());
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(receipt);
        } catch (IllegalArgumentException invalid) {
            return problem(HttpStatus.BAD_REQUEST, "ASSISTANT_CALCULATION_INVALID");
        } catch (ReferenceFormula.FormulaUnavailable unavailable) {
            return switch (unavailable.status) {
                case 401, 403 -> problem(HttpStatus.FORBIDDEN, "ASSISTANT_EVIDENCE_FORBIDDEN");
                case 404 -> problem(HttpStatus.NOT_FOUND, "ASSISTANT_EVIDENCE_MISSING");
                default -> problem(HttpStatus.SERVICE_UNAVAILABLE, "ASSISTANT_UNAVAILABLE");
            };
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return problem(HttpStatus.SERVICE_UNAVAILABLE, "ASSISTANT_UNAVAILABLE");
        } catch (IOException | JacksonException dependency) {
            return problem(HttpStatus.SERVICE_UNAVAILABLE, "ASSISTANT_UNAVAILABLE");
        } finally {
            calculations.release();
        }
    }

    static ResponseEntity<ProblemDetail> problem(HttpStatus status, String code) {
        var detail = ProblemDetail.forStatus(status);
        detail.setProperty("code", code);
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(detail);
    }

    private void recordUsage(LocalIntentModel.Usage usage) {
        recordUsage(meters, usage);
    }

    static void recordUsage(MeterRegistry meters, LocalIntentModel.Usage usage) {
        meters.counter("bizatlas.assistant.tokens", "model", usage.model(), "direction", "input").increment(usage.inputTokens());
        meters.counter("bizatlas.assistant.tokens", "model", usage.model(), "direction", "output").increment(usage.outputTokens());
    }

    @PreDestroy
    void stopStreams() {
        streams.shutdownNow();
    }

    private static Issue issue(int status) {
        return switch (status) {
            case 401, 403 -> new Issue(HttpStatus.FORBIDDEN, "ASSISTANT_EVIDENCE_FORBIDDEN");
            case 404 -> new Issue(HttpStatus.NOT_FOUND, "ASSISTANT_EVIDENCE_MISSING");
            default -> new Issue(HttpStatus.SERVICE_UNAVAILABLE, "ASSISTANT_UNAVAILABLE");
        };
    }

    private static final class AnswerStream {
        private final SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        private final AtomicReference<Thread> worker = new AtomicReference<>();
        private final AtomicBoolean disconnected = new AtomicBoolean();

        AnswerStream() {
            emitter.onCompletion(this::disconnect);
            emitter.onTimeout(() -> {
                disconnect();
                emitter.complete();
            });
            emitter.onError(failure -> disconnect());
        }

        private void disconnect() {
            disconnected.set(true);
            Thread running = worker.get();
            if (running != null) {
                running.interrupt();
            }
        }

        private void event(String name, Object payload) throws IOException {
            if (disconnected.get()) {
                throw new IOException("助手连接已关闭");
            }
            emitter.send(SseEmitter.event().name(name).data(payload, MediaType.APPLICATION_JSON));
        }

        private void failed(Issue failure) {
            try {
                event("error", new StreamFailure(failure.status().value(), failure.code()));
            } catch (IOException | IllegalStateException closed) {
                disconnect();
            }
        }
    }

    record Question(long sequence, String root, String target, String question) {}
    private record Issue(HttpStatus status, String code) {}
    private record StreamFailure(int status, String code) {}

    /** SSE 协商前仍以常规 HTTP 状态交付参数和容量错误。 */
    private static final class StreamRejected extends RuntimeException {
        private final Issue issue;

        StreamRejected(Issue issue) {
            this.issue = issue;
        }
    }
}
