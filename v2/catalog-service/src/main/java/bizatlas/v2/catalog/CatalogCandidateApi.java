package bizatlas.v2.catalog;

import java.util.Arrays;
import java.util.List;

import bizatlas.v2.contracts.directory.ReferenceDirectoryAccess;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 目录服务持有 SQL 与连接，搜索进程通过经授权的内部 HTTP 契约读取同一版本的比较候选。 */
@RestController
@RequestMapping("/internal/v2/catalog/reference/releases")
class CatalogCandidateApi {
    private static final String INVALID_QUERY = "参考目录比较参数无效";
    private static final int MAX_QUERY = 128;
    private static final int MAX_LIMIT = 25;

    private final CatalogMapper mapper;
    private final ReferenceDirectoryAccess access;

    CatalogCandidateApi(CatalogMapper mapper, ReferenceDirectoryAccess access) {
        this.mapper = mapper;
        this.access = access;
    }

    /** 复用精确发行来源摘要。SQL 只接收参数化的字面检索词，通配符无需交给调用者解释。 */
    @GetMapping("/{sequence}/candidates")
    List<String> candidates(@PathVariable int sequence, @RequestParam String q, @RequestParam String digest,
                            @RequestParam(required = false) String topic, @RequestParam int limit,
                            @AuthenticationPrincipal Jwt caller) {
        if (sequence < 1 || q.isBlank() || q.length() > MAX_QUERY || limit < 1 || limit > MAX_LIMIT
                || !digest.matches("[a-f0-9]{64}") || topic != null && !topic.matches("[a-z0-9.-]{1,96}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, INVALID_QUERY);
        }
        access.require(sequence, caller.getTokenValue());
        List<String> patterns = Arrays.stream(q.strip().split("\\s+")).distinct().map(CatalogCandidateApi::literalPattern).toList();
        return mapper.candidateKeys(sequence, digest, topic, patterns, limit);
    }

    private static String literalPattern(String term) {
        return "%" + term.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }
}
