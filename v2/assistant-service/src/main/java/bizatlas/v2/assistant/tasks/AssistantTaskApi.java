package bizatlas.v2.assistant.tasks;

import java.io.IOException;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.assistant.ReferenceAssistant;
import bizatlas.v2.assistant.history.AssistantHistoryReads.Rejected;

/** 已授权的本人以修订驱动参考任务，不接受客户端指定的账号、空间或可执行工具。 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "bizatlas.assistant", name = {"history.enabled", "history.write-enabled", "tasks.enabled"},
        havingValue = "true")
public final class AssistantTaskApi {
    private static final String ROOT = "/api/v2/assistant/reference/tasks";
    public static final String CAPABILITIES = ROOT + "/capabilities";
    public static final String PATH = ROOT + "/{taskId}";
    public static final String CANCEL = PATH + "/commands/cancel";
    public static final String COMMAND = PATH + "/commands/{action}";
    private static final int MAX_PLAN_BYTES = 2048;

    private final AssistantTasks tasks;
    private final ObjectMapper json;

    AssistantTaskApi(AssistantTasks tasks, ObjectMapper json) {
        this.tasks = tasks;
        this.json = json;
    }

    /** 只为当前能读私有任务的本人公开控件权限，使用实际 JWT 的已授 scope。 */
    @GetMapping(CAPABILITIES)
    ResponseEntity<Capabilities> capabilities(@AuthenticationPrincipal Jwt caller) throws IOException, InterruptedException {
        tasks.confirmOwner(caller.getTokenValue());
        var scopes = new JwtGrantedAuthoritiesConverter().convert(caller).stream()
                .map(authority -> authority.getAuthority()).toList();
        boolean write = scopes.contains("SCOPE_assistant.history.write");
        boolean run = write && scopes.contains("SCOPE_assistant.tools.read") && scopes.contains("SCOPE_assistant.explain");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Capabilities(write, run, write));
    }

    /** 按本人和幂等键创建精确参考计划，只创建任务，不执行工具。 */
    @Operation(operationId = "createReferenceTask")
    @PutMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = AssistantTasks.Plan.class)))
    ResponseEntity<AssistantTasks.View> create(@AuthenticationPrincipal Jwt caller, @PathVariable String taskId,
            HttpServletRequest request) throws IOException, InterruptedException {
        return response(tasks.create(id(taskId), plan(request), caller.getTokenValue()));
    }

    /** 已有回执按当前精确资料和本人授权重新验证。 */
    @Operation(operationId = "readReferenceTask")
    @GetMapping(PATH)
    ResponseEntity<AssistantTasks.View> get(@AuthenticationPrincipal Jwt caller, @PathVariable String taskId)
            throws IOException, InterruptedException {
        return response(tasks.get(id(taskId), caller.getTokenValue()));
    }

    /** 支持 advance、pause 和 resume，每次命令只使用请求者观察到的当前修订。 */
    @Operation(operationId = "commandReferenceTask")
    @PostMapping(COMMAND)
    ResponseEntity<AssistantTasks.View> command(@AuthenticationPrincipal Jwt caller, @PathVariable String taskId,
            @PathVariable String action, @RequestParam long expectedRevision) throws IOException, InterruptedException {
        if (expectedRevision < 1) throw AssistantTasks.reject(AssistantTaskErrorCode.INPUT_INVALID);
        return response(tasks.command(id(taskId), expectedRevision, AssistantTasks.Command.parse(action), caller.getTokenValue()));
    }

    /** 允许仍有本人写权限者取消已失去知识访问的任务，不返回任何证据。 */
    @Operation(operationId = "cancelReferenceTask")
    @PostMapping(CANCEL)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    ResponseEntity<Void> cancel(@AuthenticationPrincipal Jwt caller, @PathVariable String taskId)
            throws IOException, InterruptedException {
        tasks.cancel(id(taskId), caller.getTokenValue());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private AssistantTasks.Plan plan(HttpServletRequest request) throws IOException {
        try (var body = request.getInputStream()) {
            var input = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(ReferenceAssistant.boundedUtf8(body, MAX_PLAN_BYTES));
            if (input == null || !input.isObject()) throw AssistantTasks.reject(AssistantTaskErrorCode.INPUT_INVALID);
            var sequence = input.path("sequence");
            var source = input.path("source");
            var target = input.path("target");
            if (input.size() != (target.isMissingNode() ? 2 : 3)
                    || !sequence.isIntegralNumber() || !sequence.canConvertToLong() || !source.isTextual()
                    || !(target.isMissingNode() || target.isNull() || target.isTextual())) {
                throw AssistantTasks.reject(AssistantTaskErrorCode.INPUT_INVALID);
            }
            return new AssistantTasks.Plan(sequence.asLong(), source.asString(), target.asString(null));
        } catch (JacksonException | ValidationException malformed) {
            throw AssistantTasks.reject(AssistantTaskErrorCode.INPUT_INVALID);
        }
    }

    private static String id(String value) {
        try {
            if (UUID.fromString(value).toString().equals(value)) return value;
        } catch (IllegalArgumentException invalid) {
            throw AssistantTasks.reject(AssistantTaskErrorCode.INPUT_INVALID);
        }
        throw AssistantTasks.reject(AssistantTaskErrorCode.INPUT_INVALID);
    }

    private static ResponseEntity<AssistantTasks.View> response(AssistantTasks.View view) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view);
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ProblemDetail> rejected(BusinessException failure) {
        if (failure.error() instanceof AssistantTaskErrorCode error) return problem(error);
        return problem(AssistantTaskErrorCode.UNAVAILABLE);
    }

    @ExceptionHandler(Rejected.class)
    ResponseEntity<ProblemDetail> authority(Rejected failure) {
        return problem(switch (failure.statusCode()) {
            case 403 -> AssistantTaskErrorCode.FORBIDDEN;
            case 409 -> AssistantTaskErrorCode.SOURCE_CHANGED;
            default -> AssistantTaskErrorCode.UNAVAILABLE;
        });
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, IOException.class,
            JacksonException.class, InterruptedException.class})
    ResponseEntity<ProblemDetail> unavailable(Exception failure) {
        if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
        return problem(AssistantTaskErrorCode.UNAVAILABLE);
    }

    record Capabilities(boolean create, boolean run, boolean cancel) {}

    private static ResponseEntity<ProblemDetail> problem(AssistantTaskErrorCode error) {
        var problem = ProblemDetail.forStatusAndDetail(error.status(), error.message());
        problem.setProperty("code", error.code());
        return ResponseEntity.status(error.status()).cacheControl(CacheControl.noStore()).body(problem);
    }
}
