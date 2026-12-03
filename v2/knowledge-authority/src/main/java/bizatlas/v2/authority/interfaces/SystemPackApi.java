package bizatlas.v2.authority.interfaces;

import java.nio.charset.StandardCharsets;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.BusinessHttpStatus;
import bizatlas.v2.authority.application.SystemPacks;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.SystemPackErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;

/** 研究包根据精确发行实时生成，预览和下载使用同一授权及收窄规则。 */
@RestController
class SystemPackApi {
    static final String PATH = AuthorityApi.ROOT + "/{sequence}/maps/{topic}/system-pack";
    private static final Logger LOGGER = LoggerFactory.getLogger(SystemPackApi.class);
    private static final MediaType UTF8_MARKDOWN = new MediaType("text", "markdown", StandardCharsets.UTF_8);
    private final SystemPacks packs;

    SystemPackApi(SystemPacks packs) {
        this.packs = packs;
    }

    @GetMapping(PATH)
    ResponseEntity<Void> available(@AuthenticationPrincipal Jwt caller, @PathVariable String sequence,
                                   @PathVariable String topic, @RequestParam String module, @RequestParam String purpose) {
        var result = packs.available(AuthorityApi.identity(caller), ExactKnowledge.parseNumber(sequence), topic, module, purpose);
        AuthorityApi.requireVisible(result.decision());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<byte[]> previewOrDownload(@AuthenticationPrincipal Jwt caller, @PathVariable String sequence,
                                              @PathVariable String topic, @RequestParam String module, @RequestParam String purpose,
                                              @RequestBody SystemPacks.Selection selection) {
        var result = packs.build(AuthorityApi.identity(caller), ExactKnowledge.parseNumber(sequence), topic, module, purpose, selection);
        AuthorityApi.requireVisible(result.decision());
        var file = result.value();
        var response = ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(file.format() == SystemPacks.Format.MARKDOWN ? UTF8_MARKDOWN : MediaType.APPLICATION_JSON);
        if (file.filename() != null) {
            response.headers(headers -> headers.setContentDisposition(ContentDisposition.attachment().filename(file.filename()).build()));
        }
        return response.body(file.bytes());
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ProblemDetail> rejected(BusinessException failure) {
        return problem(failure.error(), failure.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> malformed() {
        return problem(SystemPackErrorCode.INVALID_REQUEST, SystemPackErrorCode.INVALID_REQUEST.message());
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class, JacksonException.class})
    ResponseEntity<ProblemDetail> unavailable(RuntimeException failure) {
        LOGGER.warn("知识包生成失败, failure={}", failure.getClass().getSimpleName());
        return problem(SystemPackErrorCode.UNAVAILABLE, SystemPackErrorCode.UNAVAILABLE.message());
    }

    private static ResponseEntity<ProblemDetail> problem(bizatlas.contract.error.ErrorCode error, String message) {
        int status = BusinessHttpStatus.resolve(error);
        var body = ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(status), message);
        body.setProperty("code", error.code());
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }
}
