package bizatlas.v2.assistant.history;

import java.io.IOException;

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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;

/** Production 只读取当前作者可复验的指定来源，不取回整份私有对话。 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "bizatlas.assistant.history", name = "enabled", havingValue = "true")
public class AssistantProductionGapApi {
    public static final String PATH = AssistantHistoryApi.DETAILS + "/turns/{turnId}/production-gap";
    private static final int MAX_FINDING = 25;
    private final AssistantHistoryReads reads;

    AssistantProductionGapApi(AssistantHistoryReads reads) {
        this.reads = reads;
    }

    /** 校验原始回合、当前授权及发行后仅返回选中的内容、出处和证明。 */
    @GetMapping(PATH)
    ResponseEntity<AssistantHistoryReads.ProductionGap> source(@AuthenticationPrincipal Jwt caller, @PathVariable String sessionId,
                                                                 @PathVariable String turnId, @RequestParam int finding)
            throws IOException, InterruptedException {
        AssistantHistoryApi.requireSessionId(sessionId);
        AssistantHistoryApi.requireSessionId(turnId);
        if (finding < 0 || finding >= MAX_FINDING) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(reads.productionGap(sessionId, turnId, finding, caller.getTokenValue()));
    }

    @ExceptionHandler(AssistantHistoryReads.Rejected.class)
    ResponseEntity<Void> rejected(AssistantHistoryReads.Rejected failure) {
        return ResponseEntity.status(failure.statusCode()).cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, IOException.class, JacksonException.class,
            InterruptedException.class, IllegalArgumentException.class})
    ResponseEntity<Void> unavailable(Exception failure) {
        if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
    }
}
