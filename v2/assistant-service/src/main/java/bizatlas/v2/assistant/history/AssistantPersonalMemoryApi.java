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
import tools.jackson.databind.ObjectMapper;

/** 私有记忆按现有历史读授权开放，写入口只在允许持久化的助手环境注册。 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "bizatlas.assistant.history", name = "enabled", havingValue = "true")
public class AssistantPersonalMemoryApi {
    public static final String PATH = "/api/v2/assistant/reference/memory/personal";
    public static final String DETAILS = PATH + "/{id}";
    private static final int MAX_BODY_BYTES = 8192;

    private final AssistantPersonalMemory memory;

    AssistantPersonalMemoryApi(AssistantPersonalMemory memory) {
        this.memory = memory;
    }

    /** 关键词只匹配本人保留的确认文本，响应不进入浏览器或共享缓存。 */
    @GetMapping(PATH)
    ResponseEntity<List<AssistantPersonalMemory.Entry>> find(@AuthenticationPrincipal Jwt caller,
            @RequestParam(defaultValue = "") String q) throws IOException, InterruptedException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(memory.find(caller.getTokenValue(), q));
    }

    /** 写入沿用独立写库与现有历史写权限。 */
    @RestController
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnProperty(prefix = "bizatlas.assistant.history", name = {"enabled", "write-enabled"}, havingValue = "true")
    static class Writes {
        private final AssistantPersonalMemory memory;
        private final ObjectMapper json;

        Writes(AssistantPersonalMemory memory, ObjectMapper json) {
            this.memory = memory;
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

        private AssistantPersonalMemory.Change change(HttpServletRequest input) throws IOException {
            try (var body = input.getInputStream()) {
                var parsed = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(ReferenceAssistant.boundedUtf8(body, MAX_BODY_BYTES));
                if (parsed == null || !parsed.isObject() || parsed.size() != 3) throw new Rejected(400);
                var category = parsed.path("category");
                var text = parsed.path("text");
                var expected = parsed.path("expectedRevision");
                String confirmed = text.asText("").strip();
                if (!category.isTextual() || !text.isTextual() || confirmed.isEmpty()
                        || confirmed.codePointCount(0, confirmed.length()) > AssistantPersonalMemory.MAX_TEXT_POINTS
                        || !expected.isIntegralNumber() || !expected.canConvertToLong()
                        || expected.asLong() < 0 || expected.asLong() == Long.MAX_VALUE) {
                    throw new Rejected(400);
                }
                return new AssistantPersonalMemory.Change(AssistantPersonalMemory.MemoryCategory.read(category.asText()), confirmed, expected.asLong());
            } catch (IllegalArgumentException | JacksonException invalid) {
                throw new Rejected(400);
            }
        }
    }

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
