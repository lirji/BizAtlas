package bizatlas.v2.assistant.history;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;

/** 私有历史在助手服务的可选读入口展开，权威主体由已验签的 JWT 决定。 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "bizatlas.assistant.history", name = "enabled", havingValue = "true")
public class AssistantHistoryApi {
    public static final String SESSIONS = "/api/v2/assistant/reference/sessions";
    public static final String DETAILS = SESSIONS + "/{sessionId}";
    /** 同一私有会话的短期记忆设置，由当前所有人维护。 */
    public static final String MEMORY = DETAILS + "/memory";
    private final AssistantHistoryReads reads;

    AssistantHistoryApi(AssistantHistoryReads reads) {
        this.reads = reads;
    }

    /** 列表返回本人最近的活动会话。 */
    @GetMapping(SESSIONS)
    ResponseEntity<List<AssistantHistoryReads.Session>> list(@AuthenticationPrincipal Jwt caller) throws IOException, InterruptedException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reads.list(caller.getTokenValue()));
    }

    /** 详情还原现有回执，来源已失效的回合仅显示用户自己的问题。 */
    @GetMapping(DETAILS)
    ResponseEntity<AssistantHistoryReads.Result> detail(@AuthenticationPrincipal Jwt caller, @PathVariable String sessionId)
            throws IOException, InterruptedException {
        requireSessionId(sessionId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reads.get(sessionId, caller));
    }

    /** 只返回启停及世代，历史原问题和派生内容不进入管理接口。 */
    @GetMapping(MEMORY)
    ResponseEntity<AssistantHistoryReads.MemorySettings> memory(@AuthenticationPrincipal Jwt caller, @PathVariable String sessionId)
            throws IOException, InterruptedException {
        requireSessionId(sessionId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reads.memory(sessionId, caller.getTokenValue()));
    }

    /** 会话与回合统一使用已有 UUID 格式。 */
    public static void requireSessionId(String sessionId) {
        try {
            if (!UUID.fromString(sessionId).toString().equals(sessionId)) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    @ExceptionHandler(AssistantHistoryReads.Rejected.class)
    ResponseEntity<Void> rejection(AssistantHistoryReads.Rejected failure) {
        return ResponseEntity.status(failure.status).cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, IOException.class, JacksonException.class,
            InterruptedException.class, IllegalArgumentException.class})
    ResponseEntity<Void> unavailable(Exception failure) {
        if (failure instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
    }
}
