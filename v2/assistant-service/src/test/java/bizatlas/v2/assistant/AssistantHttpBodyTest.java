package bizatlas.v2.assistant;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class AssistantHttpBodyTest {
    @Test
    @Timeout(6)
    void appliesDeadlineAfterHeadersAndInitialBodyArrive() throws Exception {
        stalledBody(false);
        stalledBody(true);
    }

    private void stalledBody(boolean project) throws Exception {
        var firstChunk = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write('{');
                exchange.getResponseBody().flush();
                firstChunk.countDown();
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        try (var client = ReferenceAssistant.transport()) {
            try {
                var request = request(server, Duration.ofSeconds(1));
                if (project) {
                    assertThrows(HttpTimeoutException.class, () -> AssistantReadTools.projectReceipt(83, "fixture", 1, client, request));
                } else {
                    assertThrows(HttpTimeoutException.class, () -> AssistantHttpBody.read(client, request, 8));
                }
                assertTrue(firstChunk.await(0, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    @Timeout(6)
    void retainsDenialWithoutWaitingForTheErrorBody() throws Exception {
        var release = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(403, 0);
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        try (var client = ReferenceAssistant.transport()) {
            try {
                var denial = AssistantHttpBody.read(client, request(server, Duration.ofSeconds(2)), 1);
                assertEquals(403, denial.statusCode());
                assertArrayEquals(new byte[0], denial.body());
            } finally {
                release.countDown();
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    @Timeout(6)
    void rejectsOversizeAndKeepsAnExactSizeResponse() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        byte[] body = {1, 2, 3};
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try (var client = ReferenceAssistant.transport()) {
            var request = request(server, Duration.ofSeconds(3));
            assertThrows(IOException.class, () -> AssistantHttpBody.read(client, request, 2));
            assertArrayEquals(body, AssistantHttpBody.read(client, request, body.length).body());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void projectPreservesSizeValidationCode() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                byte[] body = new byte[65537];
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try (var client = ReferenceAssistant.transport()) {
            var failure = assertThrows(bizatlas.contract.error.ValidationException.class, () ->
                    AssistantReadTools.projectReceipt(83, "fixture", 1, client, request(server, Duration.ofSeconds(3))));
            assertEquals(AssistantErrorCode.INPUT_TOO_LARGE, failure.error());
        } finally {
            server.stop(0);
        }
    }

    private static HttpRequest request(HttpServer server, Duration timeout) {
        var target = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        return HttpRequest.newBuilder(target).timeout(timeout).GET().build();
    }
}
