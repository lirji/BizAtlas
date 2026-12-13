package bizatlas.v2.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import bizatlas.v2.contracts.directory.ReferenceDirectoryAccess;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

class ReferenceDirectoryAccessTest {
    private static final int RELEASE = 81;
    private static final String DIGEST = "b".repeat(64);
    private static final String MODULE = "module.fixture.catalog";
    private static final String BEARER = "already-issued-reader-token";

    @Test
    void warmsDirectoryThenRejectsSameTokenAfterGrantRevocationAndAccountDisable() throws Exception {
        var status = new AtomicInteger(200);
        var authority = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            authority.createContext("/api/v2/knowledge/reference/releases/81/memberships/verify", exchange -> {
                try (exchange) {
                    assertEquals("POST", exchange.getRequestMethod());
                    assertEquals("Bearer " + BEARER, exchange.getRequestHeaders().getFirst("Authorization"));
                    assertEquals("{\"references\":[]}", new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                    byte[] body = "{\"sequence\":81,\"policyEpoch\":5,\"members\":[]}".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(status.get(), body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            authority.start();
            var json = new ObjectMapper();
            var access = new ReferenceDirectoryAccess("http://127.0.0.1:" + authority.getAddress().getPort(), json);
            var module = new CatalogEntry(RELEASE, DIGEST, "fixture", MODULE, "目录模块", "持久投影");
            var mapper = (CatalogMapper) Proxy.newProxyInstance(CatalogMapper.class.getClassLoader(),
                    new Class<?>[]{CatalogMapper.class}, (proxy, method, parameters) -> switch (method.getName()) {
                        case "find" -> module;
                        case "candidateKeys" -> List.of(MODULE);
                        default -> throw new AssertionError(method.getName());
                    });
            var settings = new CatalogCacheSettings(false, "", 8, Duration.ofSeconds(45), Duration.ofSeconds(2),
                    Duration.ofSeconds(60), Duration.ZERO, Duration.ofSeconds(2));
            var meters = new SimpleMeterRegistry();
            try {
                var cache = new CatalogLookupCache(mapper, null, json, settings, meters);
                var api = new CatalogApi(new ReleaseCatalog(mapper, cache), access, meters);
                var candidates = new CatalogCandidateApi(mapper, access);
                var caller = Jwt.withTokenValue(BEARER).header("alg", "fixture").subject("reader").build();
                assertEquals(module, api.module(RELEASE, MODULE, caller));
                assertEquals(List.of(MODULE), candidates.candidates(RELEASE, "目录", DIGEST, null, 5, caller));

                status.set(403);
                assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                        () -> api.module(RELEASE, MODULE, caller)).getStatusCode());
                assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                        () -> candidates.candidates(RELEASE, "目录", DIGEST, null, 5, caller)).getStatusCode());

                status.set(200);
                assertEquals(module, api.module(RELEASE, MODULE, caller));
                status.set(403);
                assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                        () -> api.module(RELEASE, MODULE, caller)).getStatusCode());

                status.set(401);
                assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ResponseStatusException.class,
                        () -> api.module(RELEASE, MODULE, caller)).getStatusCode());

                status.set(503);
                assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ResponseStatusException.class,
                        () -> api.module(RELEASE, MODULE, caller)).getStatusCode());
                assertEquals(6, meters.get(CatalogLookupCache.PHASE_METRIC).tag("phase", "authorization").timer().count());
                assertEquals(1, meters.get(CatalogLookupCache.PHASE_METRIC).tag("phase", "mysql_find").timer().count());
            } finally {
                meters.close();
            }
        } finally {
            authority.stop(0);
        }
    }
}
