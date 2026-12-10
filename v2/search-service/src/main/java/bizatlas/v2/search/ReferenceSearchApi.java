package bizatlas.v2.search;

import java.io.IOException;
import java.util.List;

import bizatlas.v2.contracts.directory.ReferenceDirectoryAccess;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 精确发行的参考目录搜索只返回可回读的稳定模块键和来源定位。 */
@RestController
@Import(ReferenceDirectoryAccess.class)
@RequestMapping("/api/v2/search/reference/releases")
class ReferenceSearchApi {
    private static final int MAX_TEXT_LENGTH = 128;
    private static final int MAX_RESULTS = 25;
    private static final String INVALID_QUERY = "请输入有效的检索词、专题和结果数量";
    private static final String RELEASE_UNAVAILABLE = "未装载该参考目录发行";
    private static final String PROVIDER_UNAVAILABLE = "参考目录搜索暂不可用";
    private static final String EXTERNAL_EMBEDDING_SCOPE = "SCOPE_search.embedding.external";
    private final SearchSnapshot snapshot;
    private final SearchProvider provider;
    private final ReferenceDirectoryAccess access;

    ReferenceSearchApi(SearchSnapshot snapshot, SearchProvider provider, ReferenceDirectoryAccess access) {
        this.snapshot = snapshot;
        this.provider = provider;
        this.access = access;
    }

    /** 搜索结果以请求的精确发行回读，未装载的发行返回 404。 */
    @GetMapping("/{sequence}/modules")
    Result search(@PathVariable int sequence, @RequestParam String q,
                  JwtAuthenticationToken caller,
                  @RequestParam(required = false) String topic, @RequestParam(defaultValue = "10") int limit) {
        if (sequence != snapshot.sequence()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, RELEASE_UNAVAILABLE);
        }
        if (q.isBlank() || q.length() > MAX_TEXT_LENGTH || limit < 1 || limit > MAX_RESULTS
                || topic != null && !topic.matches("[a-z0-9.-]{1,96}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, INVALID_QUERY);
        }
        access.require(sequence, caller.getToken().getTokenValue());
        try {
            boolean mayEmbed = caller.getAuthorities().stream()
                    .anyMatch(authority -> EXTERNAL_EMBEDDING_SCOPE.equals(authority.getAuthority()));
            return new Result(sequence, snapshot.sourceSha256(),
                    provider.findModuleKeys(q.strip(), topic, limit, caller.getToken().getTokenValue(), mayEmbed));
        } catch (IOException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, PROVIDER_UNAVAILABLE, unavailable);
        }
    }

    record Result(int sequence, String sourceSha256, List<String> moduleKeys) {}
}
