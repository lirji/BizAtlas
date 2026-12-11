package bizatlas.v2.search;

import java.io.IOException;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.contracts.SearchFacets;
import io.swagger.v3.oas.annotations.Hidden;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.util.MultiValueMap;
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
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(PublishedKnowledgeSearchApi.class);
    static final String PATH = "/api/v2/search/reference/releases/{sequence}/knowledge";
    static final String MEMORY_PATH = "/internal/v2/search/reference/releases/{sequence}/knowledge";
    static final String PAGE = "/api/v2/search/reference/releases/{sequence}/knowledge-page";
    private static final int MAX_QUERY_LENGTH = 128;
    private static final int MAX_MCP_QUERY_LENGTH = 200;
    private static final int MAX_RESULTS = 25;
    private static final String OPENAI_EMBEDDING_SCOPE = "SCOPE_search.embedding.openai";
    private final PublishedKnowledgeSearch search;

    PublishedKnowledgeSearchApi(PublishedKnowledgeSearch search) {
        this.search = search;
    }

    /** MCP 使用确定性续页，既有助手候选接口继续遵循它的短列表契约。 */
    @GetMapping(PAGE)
    ResponseEntity<?> page(@AuthenticationPrincipal Jwt user, @PathVariable long sequence,
            @RequestParam(defaultValue = "") String q, @RequestParam(required = false) String topic,
            @RequestParam(required = false) String cursor, @RequestParam(required = false) String view,
            @RequestParam MultiValueMap<String, String> parameters) {
        boolean faceted = SearchFacets.VIEW.equals(view);
        if (sequence < 1 || sequence > 0xffff_ffffL || !faceted && q.isBlank() || view != null && !faceted
                || q.codePointCount(0, q.length()) > MAX_MCP_QUERY_LENGTH
                || topic != null && !topic.matches("[a-z][a-z0-9-]{0,79}") || cursor != null && cursor.length() > 240) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var filters = faceted ? filters(parameters) : Map.<String, List<String>>of();
        try {
            var query = new PublishedKnowledgeSearch.PageQuery(sequence, q.strip(), topic == null ? "" : topic,
                    user.getClaimAsString("iss"), user.getSubject());
            var page = faceted ? search.faceted(query, cursor, user.getTokenValue(), filters) : search.page(query, cursor, user.getTokenValue());
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(page);
        } catch (PublishedKnowledgeSearch.Unavailable source) {
            var status = source.authority ? switch (source.status) {
                case 400 -> HttpStatus.BAD_REQUEST;
                case 401, 403 -> HttpStatus.FORBIDDEN;
                case 404 -> HttpStatus.NOT_FOUND;
                default -> HttpStatus.SERVICE_UNAVAILABLE;
            } : HttpStatus.SERVICE_UNAVAILABLE;
            if (status.is5xxServerError()) {
                LOG.warn("搜索分页依赖未返回结果，来源 {} 状态 {}", source.authority ? "Authority" : "Elasticsearch", source.status);
            }
            throw new ResponseStatusException(status);
        } catch (ValidationException invalidCursor) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        } catch (IOException | JacksonException unavailable) {
            var detail = unavailable instanceof InfrastructureException rejected ? rejected.error().code() : unavailable.getClass().getSimpleName();
            LOG.warn("搜索分页依赖回执不可用，原因 {}", detail);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    private static Map<String, List<String>> filters(MultiValueMap<String, String> parameters) {
        var values = new HashMap<String, List<String>>();
        SearchFacets.DIMENSIONS.forEach(dimension -> {
            if (parameters.containsKey(dimension)) values.put(dimension, parameters.get(dimension));
        });
        try {
            return SearchFacets.normalize(values);
        } catch (ValidationException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    /** 私有记忆必须走专用路径。旧制品拒绝该地址，不能把未知参数默认为语义搜索。 */
    @Hidden
    @GetMapping(MEMORY_PATH)
    ResponseEntity<PublishedKnowledgeSearch.Result> memorySearch(JwtAuthenticationToken caller, @PathVariable long sequence,
                                                                @RequestParam String q, @RequestParam(defaultValue = "10") int limit) {
        return search(caller, sequence, q, limit, true);
    }

    /** 限定规模，依赖失联时终止披露。 */
    @GetMapping(PATH)
    ResponseEntity<PublishedKnowledgeSearch.Result> search(JwtAuthenticationToken caller, @PathVariable long sequence,
                                                          @RequestParam String q, @RequestParam(defaultValue = "10") int limit,
                                                          @RequestParam(defaultValue = "false") boolean lexicalOnly) {
        if (sequence < 1 || sequence > 0xffff_ffffL || q.isBlank() || q.length() > MAX_QUERY_LENGTH || limit < 1 || limit > MAX_RESULTS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        try {
            boolean mayEmbed = !lexicalOnly && caller.getAuthorities().stream()
                    .anyMatch(authority -> OPENAI_EMBEDDING_SCOPE.equals(authority.getAuthority()));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(search.search(sequence, q.strip(), limit, caller.getToken().getTokenValue(), mayEmbed));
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
