package bizatlas.v2.assistant;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AssistantReadsTest {
    @Test
    void sharesConnectionsButEachSearchKeepsItsOwnTokenAndCancellation() throws Exception {
        var ports = new CopyOnWriteArrayList<Integer>();
        var tokens = new CopyOnWriteArrayList<String>();
        var otherStarted = new CountDownLatch(1);
        var blocked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        var reads = new AssistantHttpRuntime().assistantReads(new SimpleMeterRegistry());
        try (reads; var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setExecutor(workers);
            server.createContext("/", exchange -> {
                try (exchange) {
                    ports.add(exchange.getRemoteAddress().getPort());
                    tokens.add(exchange.getRequestHeaders().getFirst("Authorization"));
                    if (exchange.getRequestURI().getQuery().contains("q=slow")) {
                        blocked.countDown();
                        release.await(5, TimeUnit.SECONDS);
                        return;
                    }
                    if (exchange.getRequestURI().getQuery().contains("q=other")) {
                        otherStarted.countDown();
                        release.await(5, TimeUnit.SECONDS);
                    }
                    var body = "{\"sequence\":83,\"references\":[]}".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                } catch (InterruptedException cancelled) {
                    Thread.currentThread().interrupt();
                }
            });
            server.start();
            try {
                for (String token : List.of("alpha", "beta")) {
                    assertTrue(ReferenceAnswer.search(83, "quick", token, reads.client(), origin, 1).isEmpty());
                }
                assertEquals(ports.get(0), ports.get(1));
                var slow = workers.submit(() -> {
                    try {
                        return ReferenceAnswer.search(83, "slow", "alpha", reads.client(), origin, 1);
                    } catch (InterruptedException cancelled) {
                        interrupted.countDown();
                        throw cancelled;
                    }
                });
                assertTrue(blocked.await(3, TimeUnit.SECONDS));
                var other = workers.submit(() -> ReferenceAnswer.search(83, "other", "beta", reads.client(), origin, 1));
                assertTrue(otherStarted.await(3, TimeUnit.SECONDS));
                assertTrue(slow.cancel(true));
                assertTrue(interrupted.await(3, TimeUnit.SECONDS));
                release.countDown();
                assertTrue(other.get(3, TimeUnit.SECONDS).isEmpty());
                assertEquals(List.of("Bearer alpha", "Bearer beta", "Bearer alpha", "Bearer beta"), tokens);
            } finally {
                release.countDown();
                server.stop(0);
            }
        }
        assertTrue(reads.client().awaitTermination(java.time.Duration.ofSeconds(3)));
    }
}
