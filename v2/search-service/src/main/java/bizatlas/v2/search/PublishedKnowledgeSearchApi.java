package bizatlas.v2.search;

import java.io.IOException;

import bizatlas.contract.error.ValidationException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;

/** 已发布知识搜索提供经当期发行复核的精确引用。 */
@RestController
@ConditionalOnProperty(prefix = "bizatlas.search.publication", name = "enabled", havingValue = "true")
class PublishedKnowledgeSearchApi {
    static final String PATH = "/api/v2/search/reference/releases/{sequence}/knowledge";
    static final String PAGE = "/api/v2/search/reference/releases/{sequence}/knowledge-page";
    private static final int MAX_QUERY_LENGTH = 128;
    private static final int MAX_MCP_QUERY_LENGTH = 200;
    private static final int MAX_RESULTS = 25;
    private final PublishedKnowledgeSearch search;

    PublishedKnowledgeSearchApi(PublishedKnowledgeSearch search) {
        this.search = search;
    }

    /** MCP 使用确定性续页，既有助手候选接口继续遵循它的短列表契约。 */
    @GetMapping(PAGE)
    ResponseEntity<PublishedKnowledgeSearch.KnowledgePage> page(@AuthenticationPrincipal Jwt user, @PathVariable long sequence,
            @RequestParam String q, @RequestParam(required = false) String topic,
            @RequestParam(required = false) String cursor) {
        if (sequence < 1 || sequence > 0xffff_ffffL || q.isBlank() || q.codePointCount(0, q.length()) > MAX_MCP_QUERY_LENGTH
                || topic != null && !topic.matches("[a-z][a-z0-9-]{0,79}") || cursor != null && cursor.length() > 240) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        try {
            var query = new PublishedKnowledgeSearch.PageQuery(sequence, q.strip(), topic == null ? "" : topic,
                    user.getClaimAsString("iss"), user.getSubject());
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(search.page(query, cursor, user.getTokenValue()));
        } catch (PublishedKnowledgeSearch.Unavailable source) {
            var status = source.authority ? switch (source.status) {
                case 400 -> HttpStatus.BAD_REQUEST;
                case 401, 403 -> HttpStatus.FORBIDDEN;
                case 404 -> HttpStatus.NOT_FOUND;
                default -> HttpStatus.SERVICE_UNAVAILABLE;
            } : HttpStatus.SERVICE_UNAVAILABLE;
            throw new ResponseStatusException(status);
        } catch (ValidationException invalidCursor) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        } catch (IOException | JacksonException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    /** 限定规模，依赖失联时终止披露。 */
    @GetMapping(PATH)
    ResponseEntity<PublishedKnowledgeSearch.Result> search(@AuthenticationPrincipal Jwt user, @PathVariable long sequence,
                                                          @RequestParam String q, @RequestParam(defaultValue = "10") int limit) {
        if (sequence < 1 || sequence > 0xffff_ffffL || q.isBlank() || q.length() > MAX_QUERY_LENGTH || limit < 1 || limit > MAX_RESULTS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(search.search(sequence, q.strip(), limit, user.getTokenValue()));
        } catch (PublishedKnowledgeSearch.Unavailable source) {
            var status = source.authority ? switch (source.status) {
                case 401, 403 -> HttpStatus.FORBIDDEN;
                case 404 -> HttpStatus.NOT_FOUND;
                default -> HttpStatus.SERVICE_UNAVAILABLE;
            } : HttpStatus.SERVICE_UNAVAILABLE;
            throw new ResponseStatusException(status);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        } catch (IOException | JacksonException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
