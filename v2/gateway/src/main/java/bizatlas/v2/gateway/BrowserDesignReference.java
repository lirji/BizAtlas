package bizatlas.v2.gateway;

import java.util.LinkedHashMap;
import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** 浏览器产品设计目录使用共享的知识读取会话与权威代理。 */
@RestController
@Profile("browser-preview")
@ConditionalOnProperty(name = BrowserPreviewSecurity.READING_ENABLED, havingValue = "true")
class BrowserDesignReference {
    private static final String DESIGN = "/design";
    private static final String AUTHORITY_PATH = "/api/v2/knowledge/reference/releases" + DESIGN;
    private static final List<String> PARAMETERS = List.of("purpose", "release", "kind", "q", "domain", "cursor", "module");
    private final BrowserPublication publication;

    BrowserDesignReference(BrowserPublication publication) { this.publication = publication; }

    /** 显式保留查询字段，避免重复参数让浏览器和权威选择不同用途。 */
    @GetMapping(BrowserPreviewSecurity.ROOT + BrowserPublication.PREFIX + DESIGN)
    Mono<Void> browse(@RequestParam MultiValueMap<String, String> query, ServerWebExchange exchange,
                      OAuth2AuthenticationToken user) {
        var values = new LinkedHashMap<String, String>();
        for (String name : PARAMETERS) {
            var parameter = query.get(name);
            if (parameter == null) continue;
            if (parameter.size() != 1) {
                exchange.getResponse().setStatusCode(HttpStatus.BAD_REQUEST);
                exchange.getResponse().getHeaders().setCacheControl(CacheControl.noStore());
                return exchange.getResponse().setComplete();
            }
            values.put(name, parameter.getFirst());
        }
        return publication.forward(exchange, user, publication.authorityGet(uri -> {
            var path = uri.path(AUTHORITY_PATH);
            values.forEach((name, ignored) -> path.queryParam(name, "{" + name + "}"));
            return path.build(values);
        }));
    }
}
