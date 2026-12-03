package bizatlas.v2.authority.interfaces;

import java.util.UUID;

import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.application.ReadPublishedMedia;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.KnowledgeErrorCode;
import bizatlas.v2.authority.domain.ReadingPurpose;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;

/** 精确发行下的编辑器媒体，不授予草稿或审核管理权限。 */
@RestController
@RequestMapping(AuthorityApi.ROOT + "/{sequence}/read/{id}/{version}/media")
class PublishedMediaApi {
    private static final Logger LOGGER = LoggerFactory.getLogger(PublishedMediaApi.class);
    private final ReadPublishedMedia media;

    PublishedMediaApi(ReadPublishedMedia media) {
        this.media = media;
    }

    /** 元数据便于正文和产品设计共用相同的结构化展示。 */
    @GetMapping
    ResponseEntity<ReadPublishedMedia.Media> media(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
                                                   @PathVariable String id, @PathVariable String version,
                                                   @RequestParam(required = false) String purpose) {
        var result = media.media(AuthorityApi.identity(user), ExactKnowledge.parse(sequence, id, version), ReadingPurpose.parse(purpose));
        AuthorityApi.requireVisible(result.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result.value());
    }

    /** 输出送审前已归一化的 PNG，禁止缓存以免绕过撤回。 */
    @GetMapping(value = "/{asset}", produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> image(@AuthenticationPrincipal Jwt user, @PathVariable String sequence,
                                 @PathVariable String id, @PathVariable String version, @PathVariable String asset,
                                 @RequestParam(required = false) String purpose) {
        var result = media.image(AuthorityApi.identity(user), ExactKnowledge.parse(sequence, id, version),
                ReadingPurpose.parse(purpose), assetId(asset));
        AuthorityApi.requireVisible(result.decision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG).body(result.value());
    }

    private static String assetId(String input) {
        try {
            if (UUID.fromString(input).toString().equals(input)) return input;
        } catch (IllegalArgumentException invalid) {
            throw new ValidationException(KnowledgeErrorCode.INVALID_ASSET_ID);
        }
        throw new ValidationException(KnowledgeErrorCode.INVALID_ASSET_ID);
    }

    @ExceptionHandler(ValidationException.class)
    ResponseEntity<Void> invalid() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
    }

    /** 权威快照不可读时，客户端收到可重试故障而不是旧图片。 */
    @ExceptionHandler({DataAccessException.class, TransactionException.class, JacksonException.class, ReadPublishedMedia.Unavailable.class})
    ResponseEntity<Void> unavailable(RuntimeException failure) {
        LOGGER.warn("知识发行素材读取失败, failure={}", failure.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore()).build();
    }
}
