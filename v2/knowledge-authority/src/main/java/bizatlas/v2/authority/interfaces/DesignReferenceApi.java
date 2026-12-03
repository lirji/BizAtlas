package bizatlas.v2.authority.interfaces;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.application.ReadDesignReference;
import bizatlas.v2.authority.domain.ExactKnowledge;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;

/** 产品设计目录沿用权威的当前访问检查和用途门禁。 */
@RestController
class DesignReferenceApi {
    private static final Logger LOGGER = LoggerFactory.getLogger(DesignReferenceApi.class);
    private final ReadDesignReference read;

    DesignReferenceApi(ReadDesignReference read) { this.read = read; }

    /** 返回实际命中的发行和选集，供前端固定后续翻页及知识跳转。 */
    @GetMapping(AuthorityApi.ROOT + "/design")
    ResponseEntity<ReadDesignReference.Catalog> browse(@AuthenticationPrincipal Jwt user,
        @RequestParam(required = false) String purpose, @RequestParam(required = false) String release,
        @RequestParam(required = false) String kind, @RequestParam(required = false) String q,
        @RequestParam(required = false) String domain, @RequestParam(required = false) String cursor,
        @RequestParam(required = false) String module) {
        var filter = ReadDesignReference.Filter.parse(kind, q, domain, cursor, module);
        var result = read.browse(AuthorityApi.identity(user), ReadingPurpose.parse(purpose),
                release == null ? null : ExactKnowledge.parseNumber(release), filter);
        AuthorityApi.requireVisible(result.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result.value());
    }

    @ExceptionHandler(ValidationException.class)
    ResponseEntity<Void> invalid() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
    }

    /** 快照查询失败时交付可重试状态，避免缓存或回退导致旧目录重新出现。 */
    @ExceptionHandler({DataAccessException.class, TransactionException.class, JacksonException.class})
    ResponseEntity<Void> unavailable(RuntimeException failure) {
        LOGGER.warn("产品设计目录读取失败, failure={}", failure.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
    }
}
