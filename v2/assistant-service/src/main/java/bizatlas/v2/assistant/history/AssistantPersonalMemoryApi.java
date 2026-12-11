package bizatlas.v2.assistant.history;

import java.io.IOException;
import java.util.List;

import bizatlas.v2.assistant.ReferenceAssistant;
import bizatlas.v2.assistant.history.AssistantHistoryReads.Rejected;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 私有记忆按现有历史读授权开放，写入口只在允许持久化的助手环境注册。 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "bizatlas.assistant.history", name = "enabled", havingValue = "true")
public class AssistantPersonalMemoryApi {
    public static final String PATH = "/api/v2/assistant/reference/memory/personal";
    public static final String DETAILS = PATH + "/{id}";
    public static final String SETTINGS = PATH + "/settings";
    public static final String CANDIDATES = PATH + "/candidates";
    public static final String CANDIDATE = CANDIDATES + "/{id}";
    private static final int MAX_BODY_BYTES = 8192;

    private final AssistantPersonalMemory memory;
    private final AssistantAutomaticMemory automatic;

    AssistantPersonalMemoryApi(AssistantPersonalMemory memory, AssistantAutomaticMemory automatic) {
        this.memory = memory;
        this.automatic = automatic;
    }

    /** 关键词只匹配本人保留的确认文本，响应不进入浏览器或共享缓存。 */
    @GetMapping(PATH)
    ResponseEntity<List<AssistantPersonalMemory.Entry>> find(@AuthenticationPrincipal Jwt caller,
            @RequestParam(defaultValue = "") String q) throws IOException, InterruptedException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(memory.find(caller.getTokenValue(), q));
    }

    /** 查看本人自动设置，服务端未开放时返回不可用且关闭。 */
    @GetMapping(SETTINGS)
    ResponseEntity<AssistantAutomaticMemory.Settings> settings(@AuthenticationPrincipal Jwt caller) throws IOException, InterruptedException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(automatic.settings(caller.getTokenValue()));
    }

    /** 候选与确认记忆分别披露，待审正文永远不进入助手上下文。 */
    @GetMapping(CANDIDATES)
    ResponseEntity<List<AssistantAutomaticMemory.Candidate>> candidates(@AuthenticationPrincipal Jwt caller) throws IOException, InterruptedException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(automatic.pending(caller.getTokenValue()));
    }

    /** 写入沿用独立写库与现有历史写权限。 */
    @RestController
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnProperty(prefix = "bizatlas.assistant.history", name = {"enabled", "write-enabled"}, havingValue = "true")
    static class Writes {
        private final AssistantPersonalMemory memory;
        private final AssistantAutomaticMemory automatic;
        private final ObjectMapper json;

        Writes(AssistantPersonalMemory memory, AssistantAutomaticMemory automatic, ObjectMapper json) {
            this.memory = memory;
            this.automatic = automatic;
            this.json = json;
        }

        /** 显式确认输入时保存。稳定编号及预期版本让超时重试保留原语义。 */
        @PutMapping(path = DETAILS, consumes = MediaType.APPLICATION_JSON_VALUE)
        @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
                mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = AssistantPersonalMemory.Change.class)))
        ResponseEntity<AssistantPersonalMemory.Entry> save(@AuthenticationPrincipal Jwt caller, @PathVariable String id,
                HttpServletRequest input) throws IOException, InterruptedException {
            AssistantHistoryApi.requireSessionId(id);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(memory.save(caller.getTokenValue(), id, change(input)));
        }

        /** 删除成功时无正文回执，重复删除同一修订仍成功。 */
        @DeleteMapping(DETAILS)
        ResponseEntity<Void> forget(@AuthenticationPrincipal Jwt caller, @PathVariable String id,
                @RequestParam long expectedRevision) throws IOException, InterruptedException {
            AssistantHistoryApi.requireSessionId(id);
            if (expectedRevision < 1 || expectedRevision == Long.MAX_VALUE) throw new Rejected(400);
            memory.forget(caller.getTokenValue(), id, expectedRevision);
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        }

        /** 当前写授权和设置修订共同限制启停，关闭会同步清空待审正文。 */
        @PutMapping(path = SETTINGS, consumes = MediaType.APPLICATION_JSON_VALUE)
        @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
                mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = SettingsChange.class)))
        ResponseEntity<AssistantAutomaticMemory.Settings> settings(@AuthenticationPrincipal Jwt caller, HttpServletRequest input)
                throws IOException, InterruptedException {
            requireReadable(caller);
            var body = body(input);
            if (body.size() != 2 || !body.path("enabled").isBoolean()) throw new Rejected(400);
            var saved = automatic.change(caller.getTokenValue(), body.path("enabled").asBoolean(), revision(body.path("expectedRevision"), 0));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(saved);
        }

        /** 支持原文确认、修正和拒绝。发现冲突时，替换必须来自用户选中的既有精确修订。 */
        @PutMapping(path = CANDIDATE, consumes = MediaType.APPLICATION_JSON_VALUE)
        @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
                mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CandidateReview.class)))
        ResponseEntity<AssistantAutomaticMemory.ReviewReceipt> review(@AuthenticationPrincipal Jwt caller, @PathVariable String id,
                HttpServletRequest input) throws IOException, InterruptedException {
            requireReadable(caller);
            AssistantHistoryApi.requireSessionId(id);
            var saved = automatic.review(caller.getTokenValue(), id, review(body(input)));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(saved);
        }

        private AssistantAutomaticMemory.Review review(JsonNode body) {
            var action = AssistantAutomaticMemory.ReviewAction.read(body.path("action").asText(""));
            if (action == AssistantAutomaticMemory.ReviewAction.REJECT) {
                if (body.size() != 1) throw new Rejected(400);
                return new AssistantAutomaticMemory.Review(action, "", null, null);
            }
            var text = body.path("text");
            String confirmed = text.asText("").strip();
            if (!text.isTextual() || confirmed.isEmpty() || !AssistantMemoryLanguage.safe(confirmed)) throw new Rejected(400);
            var days = body.path("validDays");
            var replacement = body.path("replace");
            int size = 2 + (days.isMissingNode() ? 0 : 1) + (replacement.isMissingNode() ? 0 : 1);
            if (body.size() != size) throw new Rejected(400);
            Integer validDays = days.isMissingNode() ? null : Math.toIntExact(revision(days, 1, AssistantAutomaticMemory.MAX_VALID_DAYS));
            AssistantPersonalMemory.Reference replace = null;
            if (!replacement.isMissingNode()) {
                if (!replacement.isObject() || replacement.size() != 2) throw new Rejected(400);
                String id = replacement.path("id").asText("");
                AssistantHistoryApi.requireSessionId(id);
                replace = new AssistantPersonalMemory.Reference(id, revision(replacement.path("revision"), 1));
            }
            return new AssistantAutomaticMemory.Review(action, confirmed, validDays, replace);
        }

        private static void requireReadable(Jwt caller) {
            if (!AssistantPersonalMemory.canRead(caller)) throw new Rejected(403);
        }

        private static long revision(JsonNode input, long min) {
            return revision(input, min, Long.MAX_VALUE - 1);
        }

        private static long revision(JsonNode input, long min, long max) {
            if (!input.isIntegralNumber() || !input.canConvertToLong() || input.asLong() < min || input.asLong() > max) {
                throw new Rejected(400);
            }
            return input.asLong();
        }

        private JsonNode body(HttpServletRequest input) throws IOException {
            try (var body = input.getInputStream()) {
                var parsed = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(ReferenceAssistant.boundedUtf8(body, MAX_BODY_BYTES));
                if (parsed == null || !parsed.isObject()) throw new Rejected(400);
                return parsed;
            } catch (IllegalArgumentException | JacksonException invalid) {
                throw new Rejected(400);
            }
        }

        private AssistantPersonalMemory.Change change(HttpServletRequest input) throws IOException {
            var parsed = body(input);
            if (parsed.size() != 3) throw new Rejected(400);
            var category = parsed.path("category");
            var text = parsed.path("text");
            String confirmed = text.asText("").strip();
            if (!category.isTextual() || !text.isTextual() || confirmed.isEmpty()
                    || confirmed.codePointCount(0, confirmed.length()) > AssistantPersonalMemory.MAX_TEXT_POINTS) {
                throw new Rejected(400);
            }
            return new AssistantPersonalMemory.Change(AssistantPersonalMemory.MemoryCategory.read(category.asText()), confirmed,
                    revision(parsed.path("expectedRevision"), 0));
        }
    }

    @Schema(requiredProperties = {"enabled", "expectedRevision"})
    record SettingsChange(boolean enabled, @Schema(minimum = "0") long expectedRevision) {}

    @Schema(requiredProperties = {"action"})
    record CandidateReview(@Schema(allowableValues = {"ACCEPT", "REJECT"}) String action, String text,
                           @Schema(minimum = "1", maximum = "365") Integer validDays, AssistantPersonalMemory.Reference replace) {}

    /** 复用历史状态语义，避免在接口错误或日志回执里披露待保存正文。 */
    @RestControllerAdvice(assignableTypes = {AssistantPersonalMemoryApi.class, Writes.class,
            AssistantTeamMemoryApi.class, AssistantTeamMemoryApi.Writes.class})
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnProperty(prefix = "bizatlas.assistant.history", name = "enabled", havingValue = "true")
    static class Errors {
        @ExceptionHandler(Rejected.class)
        ResponseEntity<Void> rejected(Rejected failure) {
            return ResponseEntity.status(failure.statusCode()).cacheControl(CacheControl.noStore()).build();
        }

        @ExceptionHandler({DataAccessException.class, TransactionException.class, IOException.class, InterruptedException.class})
        ResponseEntity<Void> unavailable(Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
        }
    }
}
