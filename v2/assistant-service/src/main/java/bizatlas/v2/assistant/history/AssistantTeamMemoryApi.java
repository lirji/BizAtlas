package bizatlas.v2.assistant.history;

import java.io.IOException;

import bizatlas.v2.assistant.history.AssistantHistoryReads.Rejected;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 团队记忆试点的团队浏览和显式分享入口，所有响应禁用缓存。 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "bizatlas.assistant.history", name = {"enabled", "team-memory-enabled"}, havingValue = "true")
public class AssistantTeamMemoryApi {
    public static final String PATH = "/api/v2/assistant/reference/memory/teams/{workspace}/shares";
    public static final String DETAIL = PATH + "/{id}";
    private final AssistantTeamMemory memory;

    AssistantTeamMemoryApi(AssistantTeamMemory memory) {
        this.memory = memory;
    }

    /** 分页游标仅决定次序，团队身份由每次访问的当前 JWT 决定。 */
    @Operation(operationId = "listSharedMemory")
    @GetMapping(PATH)
    ResponseEntity<AssistantTeamMemory.SharedMemoryPage> list(@AuthenticationPrincipal Jwt caller, @PathVariable String workspace,
            @RequestParam(required = false) String after) throws IOException, InterruptedException {
        if (after != null) AssistantHistoryApi.requireSessionId(after);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(memory.list(caller.getTokenValue(), workspace, after));
    }

    /** 团队读档可独立运行，只有明确允许 Assistant 写入时才注册分享和撤回。 */
    @RestController
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnProperty(prefix = "bizatlas.assistant.history", name = {"enabled", "write-enabled", "team-memory-enabled"},
            havingValue = "true")
    static class Writes {
        private final AssistantTeamMemory memory;

        Writes(AssistantTeamMemory memory) {
            this.memory = memory;
        }

        /** 提交客户端生成的分享命令及本人确认记忆的精确修订。 */
        @Operation(operationId = "shareTeamMemory")
        @PutMapping(DETAIL)
        @ResponseStatus(HttpStatus.NO_CONTENT)
        ResponseEntity<Void> share(@AuthenticationPrincipal Jwt caller, @PathVariable String workspace, @PathVariable String id,
                @RequestParam String memoryId, @RequestParam long revision) throws IOException, InterruptedException {
            AssistantHistoryApi.requireSessionId(id);
            AssistantHistoryApi.requireSessionId(memoryId);
            if (revision < 1) throw new Rejected(400);
            memory.share(caller.getTokenValue(), workspace, id, new AssistantPersonalMemory.Reference(memoryId, revision));
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        }

        /** 只撤回这笔分享，个人记录和其他已显式授权的团队分享继续由各自命令控制。 */
        @Operation(operationId = "revokeTeamMemory")
        @DeleteMapping(DETAIL)
        @ResponseStatus(HttpStatus.NO_CONTENT)
        ResponseEntity<Void> revoke(@AuthenticationPrincipal Jwt caller, @PathVariable String workspace, @PathVariable String id)
                throws IOException, InterruptedException {
            AssistantHistoryApi.requireSessionId(id);
            memory.revoke(caller.getTokenValue(), workspace, id);
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        }
    }
}
