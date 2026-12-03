package bizatlas.v2.authority.interfaces;

import java.util.List;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.application.ReadPublication;
import bizatlas.v2.authority.application.ReadPublishedMedia;
import bizatlas.v2.authority.application.VerifyMembership;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.KnowledgeErrorCode;
import bizatlas.v2.authority.domain.ReadingPurpose;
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

    /** 行业方案沿用当前或指定探索发行，并过滤当期已失效的走查锚点。 */
    @GetMapping(AuthorityApi.ROOT + "/maps/industry-solutions")
    ResponseEntity<ReadPublication.IndustrySolutions> industrySolutions(@AuthenticationPrincipal Jwt user,
            @RequestParam(required = false) String release) {
        Long selected = release == null ? null : ExactKnowledge.parseNumber(release);
        return confirmed(read.industrySolutions(AuthorityApi.identity(user), selected));
    }

    /** 读取专题冻结目录所选模块的当前可读依赖，两端保留相同发行的精确版本。 */
    @GetMapping(AuthorityApi.ROOT + "/{sequence}/maps/{topic:[a-z0-9][a-z0-9-]{0,79}}/modules/{module}/dependencies")
    ResponseEntity<List<ReadPublication.ModuleDependency>> moduleDependencies(@AuthenticationPrincipal Jwt user,
            @PathVariable String sequence, @PathVariable String topic, @PathVariable String module) {
        return confirmed(read.moduleDependencies(AuthorityApi.identity(user), ExactKnowledge.parseNumber(sequence), topic, module));
    }

    /** 缺省知识链接在指定用途的发行内定位精确版本。 */
    @GetMapping(AuthorityApi.ROOT + "/current/{id}")
    ResponseEntity<ExactKnowledge> current(@AuthenticationPrincipal Jwt user, @PathVariable String id,
                                          @RequestParam(required = false) String release,
                                          @RequestParam(required = false) String purpose) {
        Long selected = release == null ? null : ExactKnowledge.parseNumber(release);
        new ExactKnowledge(1, id, 1);
        return confirmed(read.current(AuthorityApi.identity(user), id, selected, ReadingPurpose.parse(purpose)));
    }

    @GetMapping(AuthorityApi.ROOT + "/{sequence}/read/{id}/{version}")
    ResponseEntity<ReadPublication.Detail> detail(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
                                                   @PathVariable String id, @PathVariable String version,
                                                   @RequestParam(required = false) String purpose,
                                                   @RequestParam(defaultValue = "RESOLVED") String representation) {
        boolean raw = switch (representation) {
            case "RAW" -> true;
            case "RESOLVED" -> false;
            default -> throw new ValidationException(KnowledgeErrorCode.INVALID_REPRESENTATION);
        };
        return confirmed(read.detail(AuthorityApi.identity(user), ExactKnowledge.parse(sequence, id, version),
                ReadingPurpose.parse(purpose), raw));
    }

    @GetMapping(AuthorityApi.ROOT + "/{sequence}/read/{id}/{version}/diff")
    ResponseEntity<List<ReadPublication.Change>> compare(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
                                                         @PathVariable String id, @PathVariable String version,
                                                         @RequestParam String baseRelease, @RequestParam String baseVersion,
                                                         @RequestParam(required = false) String purpose) {
        return confirmed(read.compare(AuthorityApi.identity(user), ExactKnowledge.parse(sequence, id, version),
                ExactKnowledge.parse(baseRelease, id, baseVersion), ReadingPurpose.parse(purpose)));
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
    @ExceptionHandler({DataAccessException.class, TransactionException.class, JacksonException.class, ReadPublishedMedia.Unavailable.class})
    ResponseEntity<Void> unavailable(RuntimeException failure) {
        LOGGER.warn("知识使用权威读取失败, failure={}", failure.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
    }
}
