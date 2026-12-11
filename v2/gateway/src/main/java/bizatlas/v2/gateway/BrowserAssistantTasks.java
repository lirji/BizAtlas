package bizatlas.v2.gateway;

import java.time.Duration;

import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** 私有参考任务沿既有同源会话、CSRF 和原调用者的 Bearer 权限转发。三个任务开关各自生效。 */
@RestController
@Profile("browser-preview")
@ConditionalOnProperty(name = {BrowserAssistantHistory.ENABLED, BrowserAssistantHistory.WRITE_ENABLED,
        BrowserAssistantTasks.ENABLED, "bizatlas.gateway.reference-routes-enabled", "bizatlas.gateway.assistant-route-enabled",
        "bizatlas.gateway.assistant-task-route-enabled"}, havingValue = "true")
@RequestMapping(BrowserPreviewSecurity.ROOT + BrowserAssistantTasks.PREFIX)
class BrowserAssistantTasks {
    static final String ENABLED = "BIZATLAS_V2_WEB_ASSISTANT_TASKS_ENABLED";
    static final String PREFIX = BrowserAssistantHistory.PREFIX + "/tasks";
    static final String CAPABILITIES = "/capabilities";
    static final String DETAIL = "/{taskId}";
    static final String COMMAND = DETAIL + "/commands/{action}";
    private static final String CANCEL = DETAIL + "/commands/cancel";
    private static final int BODY_LIMIT = 2048;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(34);

    private final BrowserAssistantHistory history;
    private final WebClient gateway;

    BrowserAssistantTasks(BrowserAssistantHistory history, ObservationRegistry observations, @Value("${server.port}") int port) {
        this.history = history;
        this.gateway = WebClient.builder().baseUrl("http://127.0.0.1:" + port).observationRegistry(observations).build();
    }

    /** 开关全部生效后，继续探测 Assistant 是否已注册任务入口及该令牌的真实许可。 */
    @GetMapping(CAPABILITIES)
    Mono<Void> capabilities(ServerWebExchange exchange, OAuth2AuthenticationToken principal) {
        return history.forward(exchange, principal, gateway.get().uri(ReferenceReadRoutes.ASSISTANT_TASK_CAPABILITIES), REQUEST_TIMEOUT);
    }

    @GetMapping(DETAIL)
    Mono<Void> detail(@PathVariable String taskId, ServerWebExchange exchange, OAuth2AuthenticationToken principal) {
        return history.forward(exchange, principal, gateway.get().uri(ReferenceReadRoutes.ASSISTANT_TASK, taskId), REQUEST_TIMEOUT);
    }

    @PutMapping(path = DETAIL, consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<Void> create(@PathVariable String taskId, @RequestBody byte[] body,
                      ServerWebExchange exchange, OAuth2AuthenticationToken principal) {
        if (body.length > BODY_LIMIT) return BrowserAssistantHistory.empty(exchange, HttpStatus.PAYLOAD_TOO_LARGE);
        return history.forward(exchange, principal, gateway.put().uri(ReferenceReadRoutes.ASSISTANT_TASK, taskId)
                .contentType(MediaType.APPLICATION_JSON).bodyValue(body), REQUEST_TIMEOUT);
    }

    /** 取消不需要最新修订，且不会透传任务正文或原先的回执。 */
    @PostMapping(CANCEL)
    Mono<Void> cancel(@PathVariable String taskId, ServerWebExchange exchange, OAuth2AuthenticationToken principal) {
        return history.forward(exchange, principal, gateway.post().uri(ReferenceReadRoutes.ASSISTANT_TASK_CANCEL, taskId), REQUEST_TIMEOUT);
    }

    @PostMapping(COMMAND)
    Mono<Void> command(@PathVariable String taskId, @PathVariable String action, @RequestParam long expectedRevision,
                       ServerWebExchange exchange, OAuth2AuthenticationToken principal) {
        var command = gateway.post().uri(builder -> builder.path(ReferenceReadRoutes.ASSISTANT_TASK_COMMAND)
                .queryParam("expectedRevision", expectedRevision).build(taskId, action));
        return history.forward(exchange, principal, command, REQUEST_TIMEOUT);
    }
}
