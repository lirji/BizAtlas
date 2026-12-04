package bizatlas.v2.gateway;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 用真实回环 HTTP 下游验证起草占满时，正文、可用读链路及同一幂等键的处置。 */
class BrowserGovernanceBulkheadTest {
    private static final Duration WAIT = Duration.ofSeconds(8);
    private static final String BODY = "{\"task\":\"ready\"}";

    @Test
    void isolatesSlowGenerationBeforeReadingTheRejectedBody() throws Exception {
        CountDownLatch firstInside = new CountDownLatch(1);
        CountDownLatch allowFirstToFinish = new CountDownLatch(1);
        var upstreamCalls = new ConcurrentLinkedQueue<UpstreamCall>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try (var executor = Executors.newFixedThreadPool(2)) {
            server.setExecutor(executor);
            server.createContext("/", request -> {
                try (request) {
                    if ("GET".equals(request.getRequestMethod())) {
                        respond(request, 200);
                        return;
                    }
                    var key = request.getRequestHeaders().getFirst("Idempotency-Key");
                    upstreamCalls.add(new UpstreamCall(key, request.getRequestHeaders().getFirst("Authorization"),
                            request.getRequestURI().toString(), new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                    if ("first".equals(key)) {
                        firstInside.countDown();
                        if (!allowFirstToFinish.await(WAIT.toSeconds(), TimeUnit.SECONDS)) {
                            respond(request, 500);
                            return;
                        }
                    }
                    respond(request, "conflict-key".equals(key) ? 409 : 200);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            server.start();
            try {
                URI origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
                var governance = new BrowserGovernance(new AuthorizedBrowser(), ObservationRegistry.NOOP, origin, origin, 1);
                var first = write(new AtomicInteger(), false);
                var pending = governance.taskGenerate(first, null, 1, "first").toFuture();
                assertTrue(firstInside.await(WAIT.toSeconds(), TimeUnit.SECONDS));

                var overflowBody = new AtomicInteger();
                var overflow = write(overflowBody, false);
                governance.taskGenerate(overflow, null, 2, "retry-key").block(Duration.ofSeconds(2));
                assertEquals(HttpStatus.SERVICE_UNAVAILABLE, overflow.getResponse().getStatusCode());
                assertEquals(0, overflowBody.get());
                assertEquals(1, upstreamCalls.size());

                var expired = write(overflowBody, true);
                governance.taskGenerate(expired, null, 2, "expired").block(WAIT);
                assertEquals(HttpStatus.UNAUTHORIZED, expired.getResponse().getStatusCode());
                assertEquals(0, overflowBody.get());

                var read = MockServerWebExchange.from(MockServerHttpRequest.get("/tasks?workspace=isolated-team"));
                governance.taskList(read, null).block(WAIT);
                assertEquals(HttpStatus.OK, read.getResponse().getStatusCode());
                allowFirstToFinish.countDown();
                pending.get(WAIT.toSeconds(), TimeUnit.SECONDS);
                assertEquals(HttpStatus.OK, first.getResponse().getStatusCode());

                // 客户端在写入正文前断开时，取消后立即释放本次许可。
                CountDownLatch bodyStarted = new CountDownLatch(1);
                var disconnect = write(false, Mono.defer(() -> {
                    bodyStarted.countDown();
                    return Mono.never();
                }));
                var disconnected = governance.taskGenerate(disconnect, null, 2, "disconnected").toFuture();
                try {
                    assertTrue(bodyStarted.await(WAIT.toSeconds(), TimeUnit.SECONDS));
                } finally {
                    disconnected.cancel(true);
                }

                var retry = write(overflowBody, false);
                governance.taskGenerate(retry, null, 2, "retry-key").block(WAIT);
                assertEquals(HttpStatus.OK, retry.getResponse().getStatusCode());
                assertEquals(1, overflowBody.get());
                assertEquals(2, upstreamCalls.size());
                assertTrue(upstreamCalls.contains(new UpstreamCall("retry-key", "Bearer session-token",
                        "/api/v2/production/content-tasks/2/generate?workspace=isolated-team", BODY)));

                var conflict = write(new AtomicInteger(), false);
                governance.taskGenerate(conflict, null, 2, "conflict-key").block(WAIT);
                assertEquals(HttpStatus.CONFLICT, conflict.getResponse().getStatusCode());
            } finally {
                allowFirstToFinish.countDown();
                server.stop(0);
            }
        }
    }

    private static MockServerWebExchange write(AtomicInteger consumed, boolean expired) {
        return write(expired, Mono.defer(() -> {
            consumed.incrementAndGet();
            return Mono.just(DefaultDataBufferFactory.sharedInstance.wrap(BODY.getBytes(StandardCharsets.UTF_8)));
        }));
    }

    private static MockServerWebExchange write(boolean expired, Mono<DataBuffer> body) {
        return MockServerWebExchange.from(MockServerHttpRequest.post("/generate?workspace=isolated-team")
                .header("X-Fixture-Expired", Boolean.toString(expired)).contentType(MediaType.APPLICATION_JSON).body(body));
    }

    private static void respond(HttpExchange request, int status) throws IOException {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        request.getResponseHeaders().set("Content-Type", "application/json");
        request.sendResponseHeaders(status, body.length);
        request.getResponseBody().write(body);
    }

    private static final class AuthorizedBrowser extends BrowserPreview {
        AuthorizedBrowser() {
            super(null, ObservationRegistry.NOOP, 18811, false);
        }

        @Override
        Mono<String> access(OAuth2AuthenticationToken principal, ServerWebExchange exchange) {
            return "true".equals(exchange.getRequest().getHeaders().getFirst("X-Fixture-Expired"))
                    ? Mono.empty() : Mono.just("session-token");
        }
    }

    private record UpstreamCall(String key, String authorization, String uri, String body) {}
}
