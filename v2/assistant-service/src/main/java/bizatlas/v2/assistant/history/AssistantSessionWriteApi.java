package bizatlas.v2.assistant.history;

import java.io.IOException;

import bizatlas.v2.assistant.ReferenceAssistant;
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
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

/** 可选的私有会话写入，每个输入都限定到当前身份和会话。 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "bizatlas.assistant.history", name = {"enabled", "write-enabled"}, havingValue = "true")
public class AssistantSessionWriteApi {
    public static final String ARCHIVE = AssistantHistoryApi.DETAILS + "/archive";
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
        String label;
        try (var body = input.getInputStream()) {
            var parsed = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(ReferenceAssistant.boundedUtf8(body, 4096));
            if (parsed == null || !parsed.isObject() || parsed.size() != 1 || !parsed.path("label").isTextual()) {
                throw new IllegalArgumentException();
            }
            label = parsed.path("label").asText().strip();
            if (label.isEmpty() || label.codePointCount(0, label.length()) > MAX_LABEL) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException | JacksonException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(writes.create(sessionId, label, caller.getTokenValue()));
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
