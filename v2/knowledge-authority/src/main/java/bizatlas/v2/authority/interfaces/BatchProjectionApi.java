package bizatlas.v2.authority.interfaces;

import java.util.Arrays;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.application.BatchProjectionExchange;
import bizatlas.v2.authority.application.BatchProjectionExchange.Component;
import bizatlas.v2.contracts.GovernanceDeadLetter;

/** 只在 Authority 内部监听器开放，投影 scope 和专属客户端必须同时匹配。 */
@RestController
@ConditionalOnProperty(name = "bizatlas.authority.batch-release.publish-enabled", havingValue = "true")
class BatchProjectionApi {
    private static final String INPUT = "/internal/v2/knowledge/exploration-batches/events/{eventId}/inputs/{name}";
    private static final String EVENT_HEADER = "Batch-Event-Sha256";
    private static final String SHA_HEADER = "Batch-Input-Sha256";
    private static final String COUNT_HEADER = "Batch-Input-Count";
    private final BatchProjectionExchange exchange;

    BatchProjectionApi(BatchProjectionExchange exchange) {
        this.exchange = exchange;
    }

    /** 只返回该服务负责的输入。原始字节、摘要和条目数来自同一条冻结记录。 */
    @GetMapping(INPUT)
    ResponseEntity<byte[]> input(@AuthenticationPrincipal Jwt user, @PathVariable String eventId, @PathVariable String name) {
        var component = authorized(user, name, eventId);
        var input = exchange.input(AuthorityApi.identity(user), eventId, component);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
                .header(EVENT_HEADER, input.event().identitySha256())
                .header(SHA_HEADER, input.sha256()).header(COUNT_HEADER, Integer.toString(input.count()))
                .body(input.payload());
    }

    /** 回执绑定已认证的组件、事件完整身份及精确输入。 */
    @PostMapping(INPUT + "/receipt")
    ResponseEntity<Void> confirm(@AuthenticationPrincipal Jwt user, @PathVariable String eventId, @PathVariable String name,
                                 @RequestBody BatchProjectionExchange.Confirmation proof) {
        var component = authorized(user, name, eventId);
        exchange.confirm(AuthorityApi.identity(user), eventId, component, proof);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static Component authorized(Jwt user, String name, String eventId) {
        var client = user == null ? null : user.getClaimAsString("azp");
        var component = Arrays.stream(Component.values())
                .filter(value -> value.code().equals(name) && value.client().equals(client)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        if (!GovernanceDeadLetter.uuid(eventId)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return component;
    }

    @ExceptionHandler(BatchProjectionExchange.Superseded.class)
    ResponseEntity<Void> superseded() {
        return ResponseEntity.status(HttpStatus.GONE).cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<Void> rejected(BusinessException failure) {
        return PublicationHttpErrors.rejected(failure);
    }
}
