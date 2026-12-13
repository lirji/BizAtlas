package bizatlas.v2.assistant;

import bizatlas.contract.error.AssistantHttpErrorCode;
import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.BusinessHttpStatus;

import bizatlas.contract.error.InfrastructureException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** 业务解释与确定性计算都沿精确契约向权威端传递当前调用者。 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AssistantReadApi {
    static final String PATH = "/api/v2/assistant/reference/graph-explanations";
    static final String CALCULATE = "/api/v2/assistant/reference/releases/{sequence}/calculations/{id}/{version}";
    static final String MODELS = "/api/v2/assistant/reference/models";
    static final String ANSWER = "/api/v2/assistant/reference/releases/{sequence}/answers";
    static final String ANSWER_STREAM = ANSWER + "/stream";
    static final String ANSWER_TOOLS = ANSWER + "/tools";
    private static final int MAX_ACTIVE_CALCULATIONS = 4;
    private static final long STREAM_TIMEOUT_MS = 65_000;
    private static final MediaType STREAM_MEDIA = new MediaType(MediaType.TEXT_EVENT_STREAM, StandardCharsets.UTF_8);
    private final Semaphore available;
    private final Semaphore calculations = new Semaphore(MAX_ACTIVE_CALCULATIONS);
    private final ExecutorService streams = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("bizatlas-answer-stream-", 0).factory());
    private final MeterRegistry meters;
    private final AssistantReads reads;

    AssistantReadApi(AssistantReads reads, MeterRegistry meters, Semaphore available) {
        this.meters = meters;
        this.reads = reads;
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
            return problem(AssistantHttpErrorCode.QUESTION_INVALID);
        }
        if (!available.tryAcquire()) {
            return problem(AssistantHttpErrorCode.BUSY);
        }
        try {
            var receipt = GraphExplanation.explain(reads.client(), sequence, input.root(), input.target(), input.question(), caller.getTokenValue(),
                    AssistantModel.mayUseExternal(caller), caller);
            if (receipt.model() != null) recordUsage(receipt.model());
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(receipt);
        } catch (GraphExplanation.SourceChanged changed) {
            return problem(AssistantHttpErrorCode.SOURCE_CHANGED);
        } catch (GraphReference.EvidenceUnavailable dependency) {
            return switch (dependency.status) {
                case 401, 403 -> problem(AssistantHttpErrorCode.EVIDENCE_FORBIDDEN);
                case 404 -> problem(AssistantHttpErrorCode.EVIDENCE_MISSING);
                default -> problem(AssistantHttpErrorCode.UNAVAILABLE);
            };
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return problem(AssistantHttpErrorCode.UNAVAILABLE);
        } catch (Exception dependency) {
            return problem(AssistantHttpErrorCode.UNAVAILABLE);
        } finally {
            available.release();
        }
    }

    /** 自动检索和图谱解释使用同一模型并发预算。 */
    @PostMapping(path = ANSWER, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> answer(@AuthenticationPrincipal Jwt caller, @PathVariable String sequence, HttpServletRequest request) {
        ReferenceAnswer.Query input;
        try {
            input = query(sequence, request, true);
        } catch (IllegalArgumentException | IOException | JacksonException malformed) {
            return problem(AssistantHttpErrorCode.QUESTION_INVALID);
        }
        if (!available.tryAcquire()) {
            return problem(AssistantHttpErrorCode.BUSY);
        }
        try {
            var receipt = ReferenceAnswer.answer(reads, Long.parseLong(sequence), input, caller, stage -> {}, false, this::recordUsage);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(receipt);
        } catch (GraphExplanation.SourceChanged changed) {
            return problem(AssistantHttpErrorCode.SOURCE_CHANGED);
        } catch (ReferenceAnswer.EvidenceUnavailable dependency) {
            var issue = issue(dependency.status);
            return problem(issue);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return problem(AssistantHttpErrorCode.UNAVAILABLE);
        } catch (Exception unavailable) {
            return problem(AssistantHttpErrorCode.UNAVAILABLE);
        } finally {
            available.release();
        }
    }

    /** 使用现有问答并发额度。多工具结果和显式启用的部分证据共用同一策略修订。 */
    @PostMapping(path = ANSWER_TOOLS, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> tools(@AuthenticationPrincipal Jwt caller, @PathVariable String sequence,
                           @RequestParam(defaultValue = "false") boolean multiple,
                           @RequestParam(defaultValue = "false") boolean allowPartial, HttpServletRequest request) {
        if (!Boolean.parseBoolean(System.getenv("BIZATLAS_V2_ASSISTANT_TOOLS_ENABLED"))) {
            return ResponseEntity.notFound().build();
        }
        if (allowPartial && !multiple) return problem(AssistantHttpErrorCode.QUESTION_INVALID);
        String question;
        try {
            question = query(sequence, request, false).question();
        } catch (IllegalArgumentException | IOException | JacksonException malformed) {
            return problem(AssistantHttpErrorCode.QUESTION_INVALID);
        }
        if (!available.tryAcquire()) {
            return problem(AssistantHttpErrorCode.BUSY);
        }
        try {
            long release = Long.parseLong(sequence);
            var receipt = multiple ? AssistantReadTools.readMultiple(release, question, caller, allowPartial, this::recordUsage)
                    : AssistantReadTools.read(release, question, caller, this::recordUsage);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(receipt);
        } catch (GraphExplanation.SourceChanged changed) {
            return problem(AssistantHttpErrorCode.SOURCE_CHANGED);
        } catch (bizatlas.contract.error.ValidationException rejected) {
            return problem(rejected.error() == ModelErrorCode.TOOL_EXECUTION_NOT_ALLOWED
                    ? AssistantHttpErrorCode.EVIDENCE_FORBIDDEN : AssistantHttpErrorCode.QUESTION_INVALID);
        } catch (JacksonException malformed) {
            return problem(multiple ? AssistantHttpErrorCode.QUESTION_INVALID : AssistantHttpErrorCode.UNAVAILABLE);
        } catch (ReferenceAnswer.EvidenceUnavailable failure) {
            return problem(issue(failure.status));
        } catch (GraphReference.EvidenceUnavailable failure) {
            return problem(issue(failure.status));
        } catch (ReferenceFormula.FormulaUnavailable failure) {
            return problem(issue(failure.status));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return problem(AssistantHttpErrorCode.UNAVAILABLE);
        } catch (Exception unavailable) {
            return problem(AssistantHttpErrorCode.UNAVAILABLE);
        } finally {
            available.release();
        }
    }

    /** 只流式交付无正文的进度，最终证据整体经过二次授权。 */
    @PostMapping(path = ANSWER_STREAM, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<SseEmitter> stream(@AuthenticationPrincipal Jwt caller, @PathVariable String sequence, HttpServletRequest request) {
        ReferenceAnswer.Query input;
        try {
            input = query(sequence, request, true);
        } catch (IllegalArgumentException | IOException | JacksonException malformed) {
            throw new StreamRejected(AssistantHttpErrorCode.QUESTION_INVALID);
        }
        if (!available.tryAcquire()) {
            throw new StreamRejected(AssistantHttpErrorCode.BUSY);
        }
        var stream = new AnswerStream();
        try {
            long release = Long.parseLong(sequence);
            streams.execute(() -> runStream(stream, release, input, caller));
        } catch (RejectedExecutionException shutdown) {
            available.release();
            throw new StreamRejected(issue(503));
        }
        return stream.response();
    }

    /** 模型选择只公开当前调用者可申请的供应商；模型执行时继续复查载荷及预算。 */
    @GetMapping(MODELS)
    ResponseEntity<AssistantModelRouter.Catalog> models(@AuthenticationPrincipal Jwt caller) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(AssistantModelRouter.deployed().catalog(caller, new ObjectMapper()));
    }

    @ExceptionHandler(StreamRejected.class)
    ResponseEntity<ProblemDetail> rejectedStream(StreamRejected rejected) {
        return problem(rejected.issue);
    }

    private void runStream(AnswerStream stream, long sequence, ReferenceAnswer.Query input, Jwt caller) {
        stream.bind();
        try {
            var receipt = ReferenceAnswer.answer(reads, sequence, input, caller,
                    stage -> stream.event("progress", stage.name()), true, this::recordUsage);
            stream.event("answer", receipt);
        } catch (GraphExplanation.SourceChanged changed) {
            stream.failed(AssistantHttpErrorCode.SOURCE_CHANGED);
        } catch (ReferenceAnswer.EvidenceUnavailable dependency) {
            stream.failed(issue(dependency.status));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception unavailable) {
            stream.failed(issue(503));
        } finally {
            available.release();
            stream.finish();
        }
    }

    private static ReferenceAnswer.Query query(String sequence, HttpServletRequest request, boolean allowKnowledgeReference)
            throws IOException {
        if (!ReferenceAssistant.validExactNumber(sequence)) {
            throw new IllegalArgumentException();
        }
        try (var body = request.getInputStream()) {
            return ReferenceAnswer.readQuery(body, allowKnowledgeReference);
        }
    }

    /** 在独立并发预算中运行已登记的公式，可在模型停用时计算。 */
    @PostMapping(path = CALCULATE, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> calculate(@AuthenticationPrincipal Jwt caller, @PathVariable String sequence, @PathVariable String id,
                                @PathVariable String version, HttpServletRequest request) {
        if (!calculations.tryAcquire()) {
            return problem(AssistantHttpErrorCode.CALCULATION_BUSY);
        }
        try {
            ReferenceFormula.Command command;
            try (var body = request.getInputStream()) {
                command = ReferenceFormula.readCommand(body);
            } catch (JacksonException | IOException malformed) {
                return problem(AssistantHttpErrorCode.CALCULATION_INVALID);
            }
            var receipt = ReferenceFormula.compute(sequence, id, version, command.label(), command.facts(), caller.getTokenValue());
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(receipt);
        } catch (IllegalArgumentException invalid) {
            return problem(AssistantHttpErrorCode.CALCULATION_INVALID);
        } catch (ReferenceFormula.FormulaUnavailable unavailable) {
            return switch (unavailable.status) {
                case 401, 403 -> problem(AssistantHttpErrorCode.EVIDENCE_FORBIDDEN);
                case 404 -> problem(AssistantHttpErrorCode.EVIDENCE_MISSING);
                default -> problem(AssistantHttpErrorCode.UNAVAILABLE);
            };
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return problem(AssistantHttpErrorCode.UNAVAILABLE);
        } catch (IOException | JacksonException dependency) {
            return problem(AssistantHttpErrorCode.UNAVAILABLE);
        } finally {
            calculations.release();
        }
    }

    static ResponseEntity<ProblemDetail> problem(AssistantHttpErrorCode error) {
        return problem(HttpStatus.valueOf(BusinessHttpStatus.resolve(error)), error);
    }

    /** 会话适配层保留原 HTTP 状态及共同的错误响应字段。 */
    static ResponseEntity<ProblemDetail> problem(HttpStatus status, AssistantHttpErrorCode error) {
        var detail = ProblemDetail.forStatus(status);
        detail.setProperty("code", error.code());
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(detail);
    }

    private void recordUsage(AssistantModel.Usage usage) {
        recordUsage(meters, usage);
    }

    static void recordUsage(MeterRegistry meters, AssistantModel.Usage usage) {
        meters.counter("bizatlas.assistant.tokens", "model", usage.model(), "direction", "input").increment(usage.inputTokens());
        meters.counter("bizatlas.assistant.tokens", "model", usage.model(), "direction", "output").increment(usage.outputTokens());
        if (usage.estimatedCost() != null) {
            meters.counter("bizatlas.assistant.estimated.cost", "model", usage.model(), "currency", usage.currency())
                    .increment(usage.estimatedCost().doubleValue());
        }
    }

    @PreDestroy
    void stopStreams() {
        streams.shutdownNow();
    }

    private static AssistantHttpErrorCode issue(int status) {
        return switch (status) {
            case 401, 403 -> AssistantHttpErrorCode.EVIDENCE_FORBIDDEN;
            case 404 -> AssistantHttpErrorCode.EVIDENCE_MISSING;
            default -> AssistantHttpErrorCode.UNAVAILABLE;
        };
    }

    static final class AnswerStream {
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

        void event(String name, Object payload) throws IOException {
            if (disconnected.get()) {
                throw new InfrastructureException(AssistantErrorCode.STREAM_CLOSED);
            }
            emitter.send(SseEmitter.event().name(name).data(payload, MediaType.APPLICATION_JSON));
        }

        void failed(AssistantHttpErrorCode failure) {
            try {
                event("error", new StreamFailure(BusinessHttpStatus.resolve(failure), failure.code()));
            } catch (IOException | IllegalStateException closed) {
                disconnect();
            }
        }

        void bind() { worker.set(Thread.currentThread()); }

        void finish() {
            worker.set(null);
            emitter.complete();
        }

        ResponseEntity<SseEmitter> response() {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Accel-Buffering", "no")
                    .contentType(STREAM_MEDIA).body(emitter);
        }
    }

    record Question(long sequence, String root, String target, String question) {}
    private record StreamFailure(int status, String code) {}

    /** SSE 协商前仍以常规 HTTP 状态交付参数和容量错误。 */
    private static final class StreamRejected extends BusinessException {
        private final AssistantHttpErrorCode issue;

        StreamRejected(AssistantHttpErrorCode issue) {
            super(issue);
            this.issue = issue;
        }
    }
}
