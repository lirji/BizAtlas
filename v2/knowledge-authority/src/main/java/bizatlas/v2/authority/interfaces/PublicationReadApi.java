package bizatlas.v2.authority.interfaces;

import java.util.List;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.application.ReadPublication;
import bizatlas.v2.authority.application.VerifyMembership;
import bizatlas.v2.authority.domain.ExactKnowledge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import tools.jackson.core.JacksonException;

/** 使用端浏览路径统一依赖知识权威及当前 OIDC 主体。 */
@RestController
class PublicationReadApi {
    private static final Logger LOGGER = LoggerFactory.getLogger(PublicationReadApi.class);
    private final ReadPublication read;

    PublicationReadApi(ReadPublication read) {
        this.read = read;
    }

    @GetMapping(AuthorityApi.ROOT + "/{sequence}/domains/{code:[a-z][a-z0-9.-]{0,190}}")
    ResponseEntity<ReadPublication.DomainPage> domain(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
                                                      @PathVariable String code) {
        return confirmed(read.domain(AuthorityApi.identity(user), ExactKnowledge.parseNumber(sequence), code));
    }

    @GetMapping(AuthorityApi.ROOT + "/maps/{topic:[a-z0-9][a-z0-9-]{0,79}}")
    ResponseEntity<ReadPublication.MapPage> map(@AuthenticationPrincipal Jwt user, @PathVariable String topic,
                                                @RequestParam(required = false) String release,
                                                @RequestParam(defaultValue = "false") boolean flowOptions) {
        Long selected = release == null ? null : ExactKnowledge.parseNumber(release);
        return confirmed(read.map(AuthorityApi.identity(user), selected, topic, flowOptions));
    }

    @GetMapping(AuthorityApi.ROOT + "/{sequence}/read/{id}/{version}")
    ResponseEntity<ReadPublication.Detail> detail(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
                                                   @PathVariable String id, @PathVariable String version) {
        return confirmed(read.detail(AuthorityApi.identity(user), ExactKnowledge.parse(sequence, id, version)));
    }

    @GetMapping(AuthorityApi.ROOT + "/{sequence}/read/{id}/{version}/diff")
    ResponseEntity<List<ReadPublication.Change>> compare(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
                                                         @PathVariable String id, @PathVariable String version,
                                                         @RequestParam String baseRelease, @RequestParam String baseVersion) {
        return confirmed(read.compare(AuthorityApi.identity(user), ExactKnowledge.parse(sequence, id, version),
                ExactKnowledge.parse(baseRelease, id, baseVersion)));
    }

    private static <T> ResponseEntity<T> confirmed(VerifyMembership.Read<T> result) {
        AuthorityApi.requireVisible(result.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result.value());
    }

    @ExceptionHandler(ValidationException.class)
    ResponseEntity<Void> invalid() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
    }

    /** 无法完成数据库或冻结资料的读校验时禁止返回旧投影。 */
    @ExceptionHandler({DataAccessException.class, TransactionException.class, JacksonException.class})
    ResponseEntity<Void> unavailable(RuntimeException failure) {
        LOGGER.warn("知识使用权威读取失败, failure={}", failure.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
    }
}
