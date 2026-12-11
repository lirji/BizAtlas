package bizatlas.v2.assistant.history;

import java.io.IOException;

import bizatlas.v2.assistant.ReferenceAssistant;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 可选的私有会话写入，每个输入都限定到当前身份和会话。 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "bizatlas.assistant.history", name = {"enabled", "write-enabled"}, havingValue = "true")
public class AssistantSessionWriteApi {
    public static final String ARCHIVE = AssistantHistoryApi.DETAILS + "/archive";
    public static final String LABEL = AssistantHistoryApi.DETAILS + "/label";
    private static final String COMMAND_ID = "Idempotency-Key";
    private static final int MAX_LABEL = 120;
    private final AssistantSessionWrites writes;
    private final ObjectMapper json;

    AssistantSessionWriteApi(AssistantSessionWrites writes, ObjectMapper json) {
        this.writes = writes;
        this.json = json;
    }

    /** 客户端生成稳定 UUID，可以在超时后使用同一 UUID 查询或重试。 */
    @PutMapping(path = AssistantHistoryApi.DETAILS, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AssistantSessionWrites.Created> create(@AuthenticationPrincipal Jwt caller, @PathVariable String sessionId,
            HttpServletRequest input) throws IOException, InterruptedException {
        AssistantHistoryApi.requireSessionId(sessionId);
        var parsed = input(input, 1);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(writes.create(sessionId, nextLabel(parsed), caller.getTokenValue()));
    }

    /** 读取时拿到的旧标题和独立命令键约束改名；原创建接口继续保留异参 409。 */
    @PutMapping(path = LABEL, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AssistantHistoryReads.Session> rename(@AuthenticationPrincipal Jwt caller, @PathVariable String sessionId,
            @RequestHeader(COMMAND_ID) String command, HttpServletRequest request) throws IOException, InterruptedException {
        AssistantHistoryApi.requireSessionId(sessionId);
        AssistantHistoryApi.requireSessionId(command);
        var parsed = input(request, 2);
        String label = nextLabel(parsed);
        var previous = parsed.path("expectedLabel");
        String expected = previous.asText("");
        if (!previous.isTextual() || expected.codePointCount(0, expected.length()) > MAX_LABEL || label.equals(expected)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(writes.rename(sessionId, command, expected, label, caller.getTokenValue()));
    }

    /** 清空绑定调用者观察到的世代，避免丢失响应后误清另一设备新建的记忆。 */
    @PutMapping(path = AssistantHistoryApi.MEMORY, consumes = MediaType.APPLICATION_JSON_VALUE)
    @RequestBody(required = true, content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = MemoryChange.class)))
    ResponseEntity<AssistantHistoryReads.MemorySettings> memory(@AuthenticationPrincipal Jwt caller,
            @PathVariable String sessionId, HttpServletRequest request) throws IOException, InterruptedException {
        AssistantHistoryApi.requireSessionId(sessionId);
        var change = memoryChange(input(request));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                writes.memory(sessionId, change.enabled(), change.clear(), change.expectedGeneration(), caller.getTokenValue()));
    }

    private static MemoryChange memoryChange(JsonNode input) {
        var enabled = input.path("enabled");
        var clear = input.path("clear");
        var generation = input.path("expectedGeneration");
        boolean clearRequested = clear.asBoolean(false);
        if (!enabled.isBoolean() || !clear.isMissingNode() && !clear.isBoolean()
                || !generation.isMissingNode() && (!generation.isIntegralNumber() || !generation.canConvertToLong() || generation.asLong() < 0)
                || clearRequested && generation.isMissingNode()
                || input.size() != 1 + (clear.isMissingNode() ? 0 : 1) + (generation.isMissingNode() ? 0 : 1)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        Long expected = generation.isMissingNode() ? null : generation.asLong();
        return new MemoryChange(enabled.asBoolean(), clearRequested, expected);
    }

    /** 清空必须携带读取到的世代。普通开关操作也可携带它以拒绝其他设备已提交的设置变更。 */
    record MemoryChange(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean enabled,
                        @Schema(defaultValue = "false", requiredMode = Schema.RequiredMode.NOT_REQUIRED) boolean clear,
                        @Schema(minimum = "0", description = "clear 为 true 时必填") Long expectedGeneration) {}

    private JsonNode input(HttpServletRequest request, int fields) throws IOException {
        var parsed = input(request);
        if (parsed.size() != fields) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return parsed;
    }

    private JsonNode input(HttpServletRequest request) throws IOException {
        try (var body = request.getInputStream()) {
            var parsed = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(ReferenceAssistant.boundedUtf8(body, 4096));
            if (parsed == null || !parsed.isObject()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            return parsed;
        } catch (IllegalArgumentException | JacksonException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    private static String nextLabel(JsonNode input) {
        var field = input.path("label");
        String label = field.asText("").strip();
        if (!field.isTextual() || label.isEmpty() || label.codePointCount(0, label.length()) > MAX_LABEL) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return label;
    }

    /** 归档动作可以重试，问答原记录继续通过详情的权限与来源检查。 */
    @PostMapping(ARCHIVE)
    ResponseEntity<AssistantHistoryReads.Session> archive(@AuthenticationPrincipal Jwt caller, @PathVariable String sessionId)
            throws IOException, InterruptedException {
        AssistantHistoryApi.requireSessionId(sessionId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(writes.archive(sessionId, caller.getTokenValue()));
    }

    @ExceptionHandler(AssistantHistoryReads.Rejected.class)
    ResponseEntity<Void> rejected(AssistantHistoryReads.Rejected failure) {
        return ResponseEntity.status(failure.status).cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, IOException.class, JacksonException.class,
            InterruptedException.class, IllegalStateException.class})
    ResponseEntity<Void> unavailable(Exception failure) {
        if (failure instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
    }
}
