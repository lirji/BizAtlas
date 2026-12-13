package bizatlas.v2.assistant;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import bizatlas.contract.error.AssistantHttpErrorCode;
import bizatlas.v2.assistant.ConversationBusinessTools.ProjectInput;
import bizatlas.v2.assistant.history.AssistantHistoryApi;
import bizatlas.v2.assistant.history.AssistantHistoryReads;
import bizatlas.v2.assistant.history.AssistantPersonalMemory.Reference;
import bizatlas.v2.assistant.history.AssistantTurnWrites;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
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
import org.springframework.web.bind.annotation.PostMapping;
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
    static final String STREAM = PATH + "/stream";
    static final String CANCEL = PATH + "/cancel";
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(AssistantTurnApi.class);
    private final AssistantTurnWrites turns;
    private final ObjectMapper json;
    private final Semaphore available;
    private final MeterRegistry meters;
    private final AssistantReads reads;
    private final ExecutorService streams = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("bizatlas-turn-stream-", 0).factory());
    private final ConcurrentHashMap<String, Thread> running = new ConcurrentHashMap<>();

    AssistantTurnApi(AssistantReads reads, AssistantTurnWrites turns, ObjectMapper json, Semaphore available, MeterRegistry meters) {
        this.turns = turns;
        this.json = json;
        this.available = available;
        this.meters = meters;
        this.reads = reads;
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
            return AssistantReadApi.problem(AssistantHttpErrorCode.QUESTION_INVALID);
        }
        String token = user.getTokenValue();
        try {
            var pending = reserve(sessionId, turnId, command, token);
            if (pending.saved()) {
                return success(turns.replay(pending, user));
            }
            return generated(pending, command, user);
        } catch (AssistantHistoryReads.Rejected rejected) {
            return AssistantReadApi.problem(HttpStatus.valueOf(rejected.statusCode()), rejection(rejected));
        } catch (GraphExplanation.SourceChanged changed) {
            return AssistantReadApi.problem(AssistantHttpErrorCode.SOURCE_CHANGED);
        } catch (ReferenceAnswer.EvidenceUnavailable dependency) {
            return AssistantReadApi.problem(evidenceFailure(dependency));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return AssistantReadApi.problem(AssistantHttpErrorCode.UNAVAILABLE);
        } catch (Exception unavailable) {
            return AssistantReadApi.problem(AssistantHttpErrorCode.UNAVAILABLE);
        }
    }

    /** 已验写入和重放共用原会话事务，流中只发送阶段、已保存回执及公开错误。 */
    @PutMapping(path = STREAM, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> stream(@AuthenticationPrincipal Jwt user, @PathVariable String sessionId, @PathVariable String turnId,
                             HttpServletRequest request) {
        AssistantHistoryApi.requireSessionId(sessionId);
        AssistantHistoryApi.requireSessionId(turnId);
        Command command;
        try {
            command = command(request);
        } catch (IllegalArgumentException | JacksonException | IOException invalid) {
            return AssistantReadApi.problem(AssistantHttpErrorCode.QUESTION_INVALID);
        }
        String token = user.getTokenValue();
        try {
            var pending = reserve(sessionId, turnId, command, token);
            var stream = new AssistantReadApi.AnswerStream();
            if (pending.saved()) {
                stream.event("answer", turns.replay(pending, user));
                stream.finish();
                return stream.response();
            }
            if (!available.tryAcquire()) {
                release(pending);
                return AssistantReadApi.problem(AssistantHttpErrorCode.BUSY);
            }
            try {
                streams.execute(() -> runStream(stream, pending, command, user));
            } catch (RejectedExecutionException shutdown) {
                available.release();
                release(pending);
                return AssistantReadApi.problem(AssistantHttpErrorCode.UNAVAILABLE);
            }
            return stream.response();
        } catch (AssistantHistoryReads.Rejected rejected) {
            return AssistantReadApi.problem(HttpStatus.valueOf(rejected.statusCode()), rejection(rejected));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return AssistantReadApi.problem(AssistantHttpErrorCode.UNAVAILABLE);
        } catch (Exception unavailable) {
            return AssistantReadApi.problem(AssistantHttpErrorCode.UNAVAILABLE);
        }
    }

    /** 同步与流式回合共享指纹，已完成的回合继续按原权威证据重放。 */
    private AssistantTurnWrites.Reservation reserve(String sessionId, String turnId, Command command, String token)
            throws IOException, InterruptedException {
        return turns.reserve(sessionId, turnId, command.sequence(), command.question(), command.followUp(),
                command.model().code, command.mode().code, command.personal(), projectBinding(command.project()),
                command.knowledgeReference(), token);
    }

    /** 原所有人可停止未提交回合。终态先持久化，同一实例随后中断本机生成。 */
    @PostMapping(CANCEL)
    ResponseEntity<?> cancel(@AuthenticationPrincipal Jwt user, @PathVariable String sessionId, @PathVariable String turnId) {
        AssistantHistoryApi.requireSessionId(sessionId);
        AssistantHistoryApi.requireSessionId(turnId);
        try {
            var outcome = turns.cancel(sessionId, turnId, user.getTokenValue());
            if (outcome.lease() != null) running.computeIfPresent(outcome.lease(), (lease, worker) -> {
                worker.interrupt();
                return worker;
            });
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new StopReceipt(outcome.stopped()));
        } catch (AssistantHistoryReads.Rejected rejected) {
            return AssistantReadApi.problem(HttpStatus.valueOf(rejected.statusCode()), rejection(rejected));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return AssistantReadApi.problem(AssistantHttpErrorCode.UNAVAILABLE);
        } catch (Exception unavailable) {
            return AssistantReadApi.problem(AssistantHttpErrorCode.UNAVAILABLE);
        }
    }

    private void runStream(AssistantReadApi.AnswerStream stream, AssistantTurnWrites.Reservation pending, Command command, Jwt caller) {
        stream.bind();
        running.put(pending.lease(), Thread.currentThread());
        boolean complete = false;
        try {
            stream.event("progress", new TurnProgress("STARTING"));
            var saved = execute(pending, command, caller, stage -> stream.event("progress", new TurnProgress(stage.name())), true);
            complete = true;
            stream.event("answer", saved);
        } catch (AssistantHistoryReads.Rejected rejected) {
            stream.failed(rejection(rejected));
        } catch (GraphExplanation.SourceChanged changed) {
            stream.failed(AssistantHttpErrorCode.SOURCE_CHANGED);
        } catch (ReferenceAnswer.EvidenceUnavailable dependency) {
            stream.failed(evidenceFailure(dependency));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception unavailable) {
            stream.failed(AssistantHttpErrorCode.UNAVAILABLE);
        } finally {
            running.remove(pending.lease());
            if (!complete) release(pending);
            available.release();
            stream.finish();
        }
    }

    private ResponseEntity<?> generated(AssistantTurnWrites.Reservation pending, Command command, Jwt caller) throws Exception {
        boolean acquired = available.tryAcquire();
        boolean complete = false;
        try {
            if (!acquired) {
                return AssistantReadApi.problem(AssistantHttpErrorCode.BUSY);
            }
            var saved = execute(pending, command, caller, stage -> {}, false);
            complete = true;
            return success(saved);
        } finally {
            if (acquired) {
                available.release();
            }
            if (!complete) release(pending);
        }
    }

    private AssistantHistoryReads.Turn execute(AssistantTurnWrites.Reservation pending, Command command, Jwt caller,
                                               ReferenceAnswer.ProgressSink progress, boolean streaming) throws Exception {
        String token = caller.getTokenValue();
        turns.verifyExecution(pending, token);
        long start = System.nanoTime();
        var context = turns.context(pending, command.question(), command.mode().code, caller);
        long projectPolicy = command.project() == null && ConversationProjectMemory.requested(command.question())
                ? turns.discoverProjectRevision(pending, caller) : 0;
        boolean discoverProject = projectPolicy != 0;
        var result = ReferenceAnswer.answer(reads, command.sequence(), command.question(), caller, pending.previousQuestions(), context.window(), progress,
                streaming, usage -> AssistantReadApi.recordUsage(meters, usage), command.model(), command.mode(), command.project(),
                discoverProject, command.knowledgeReference());
        tools.jackson.databind.node.ObjectNode receipt = json.valueToTree(result);
        boolean usedProject = (command.project() != null || discoverProject) && ConversationBusinessTools.hasVerifiedProject(receipt);
        if (usedProject) receipt.put(AssistantHistoryReads.PROJECT_CONTEXT, true);
        long usedProjectPolicy = usedProject || ConversationBusinessTools.hasProjectOptions(receipt) ? projectPolicy : 0;
        return turns.complete(pending, context, usedProjectPolicy, command.question(), receipt,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), caller);
    }

    private void release(AssistantTurnWrites.Reservation pending) {
        // 已取消的虚拟线程仍需释放数据库执行权，清理期间保留 JDBC 正常使用连接的能力。
        boolean interrupted = Thread.interrupted();
        try {
            turns.fail(pending);
        } catch (RuntimeException cleanup) {
            LOG.warn("会话回合执行权暂未关闭，后续可按到期时间恢复");
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static AssistantHttpErrorCode rejection(AssistantHistoryReads.Rejected failure) {
        return switch (failure.statusCode()) {
            case 409 -> AssistantHttpErrorCode.TURN_CONFLICT;
            case 403 -> AssistantHttpErrorCode.EVIDENCE_FORBIDDEN;
            case 404 -> AssistantHttpErrorCode.SESSION_MISSING;
            default -> AssistantHttpErrorCode.UNAVAILABLE;
        };
    }

    private static AssistantHttpErrorCode evidenceFailure(ReferenceAnswer.EvidenceUnavailable failure) {
        return switch (failure.status) {
            case 401, 403 -> AssistantHttpErrorCode.EVIDENCE_FORBIDDEN;
            case 404 -> AssistantHttpErrorCode.EVIDENCE_MISSING;
            default -> AssistantHttpErrorCode.UNAVAILABLE;
        };
    }

    @PreDestroy
    void stopStreams() { streams.shutdownNow(); }

    private Command command(HttpServletRequest request) throws IOException {
        try (var body = request.getInputStream()) {
            var input = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(ReferenceAssistant.boundedUtf8(body, 4096));
            if (input == null || !input.isObject() || input.size() != 2 + (input.has("followUp") ? 1 : 0)
                    + (input.has("modelPreference") ? 1 : 0) + (input.has("workMode") ? 1 : 0)
                    + (input.has("personalMemory") ? 1 : 0) + (input.has("projectMemory") ? 1 : 0)
                    + (input.has("knowledgeReference") ? 1 : 0)
                    || !input.path("sequence").isIntegralNumber() || !input.path("question").isTextual()
                    || input.has("followUp") && !input.path("followUp").isBoolean()
                    || input.has("modelPreference") && !input.path("modelPreference").isString()
                    || input.has("workMode") && !input.path("workMode").isString()) {
                throw new IllegalArgumentException();
            }
            String sequence = input.path("sequence").asText();
            String question = ReferenceAssistant.question(input.path("question").asText());
            if (!ReferenceAssistant.validExactNumber(sequence) || question.length() > ReferenceAnswer.MAX_QUERY_LENGTH) {
                throw new IllegalArgumentException();
            }
            return new Command(Long.parseLong(sequence), question, input.path("followUp").asBoolean(false),
                    AssistantModelRouter.Selection.parse(input.path("modelPreference").asText(AssistantModelRouter.Selection.AUTO.code)),
                    AssistantModelRouter.WorkMode.parse(input.path("workMode").asText(AssistantModelRouter.WorkMode.QUESTION.code)),
                    personalReference(input), projectReference(input), ReferenceAnswer.knowledgeReference(input));
        }
    }

    private static Reference personalReference(tools.jackson.databind.JsonNode input) {
        if (!input.has("personalMemory")) return null;
        var note = input.path("personalMemory");
        var revision = note.path("revision");
        var id = note.path("id");
        if (note.size() != 2 || !id.isTextual() || !revision.isIntegralNumber() || !revision.canConvertToLong()
                || revision.asLong() < 1) throw new IllegalArgumentException();
        String uuid = id.asText();
        if (!java.util.UUID.fromString(uuid).toString().equals(uuid)) throw new IllegalArgumentException();
        return new Reference(uuid, revision.asLong());
    }

    private static ProjectInput projectReference(tools.jackson.databind.JsonNode input) {
        if (!input.has("projectMemory")) return null;
        var project = input.path("projectMemory");
        var key = project.path("id");
        var revision = project.path("revision");
        if (project.size() != 2 || !key.isTextual() || !revision.isIntegralNumber() || !revision.canConvertToInt()
                || revision.asInt() < 1) throw new IllegalArgumentException();
        String uuid = key.asText();
        if (!java.util.UUID.fromString(uuid).toString().equals(uuid)) throw new IllegalArgumentException();
        return new ProjectInput(uuid, revision.asLong());
    }

    private static String projectBinding(ProjectInput project) {
        return project == null ? null : project.key() + "@" + project.revision();
    }

    private static ResponseEntity<AssistantHistoryReads.Turn> success(AssistantHistoryReads.Turn receipt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(receipt);
    }

    private record Command(long sequence, String question, boolean followUp, AssistantModelRouter.Selection model,
                           AssistantModelRouter.WorkMode mode, Reference personal, ProjectInput project, String knowledgeReference) {}
    private record TurnProgress(String stage) {}
    private record StopReceipt(boolean stopped) {}
}
