package bizatlas.v2.assistant;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import bizatlas.contract.error.SystemException;
import bizatlas.v2.assistant.AssistantModelRouter.Provider;
import bizatlas.v2.assistant.AssistantModelRouter.Selection;
import bizatlas.v2.assistant.AssistantModelRouter.Task;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

class AssistantModelRouterTest {
    private static final Instant NOW = Instant.parse("2026-12-10T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Jwt OPENAI_CALLER = caller("assistant.model.external assistant.model.openai");
    private static final String PROVIDER_MODEL = "controlled-model-v1";
    private static final String FIXTURE_INSTRUCTIONS = "Return only a JSON object.";
    private static final String FIXTURE_INPUT = "fabricated order";
    private final ObjectMapper json = new ObjectMapper();

    @TempDir Path folder;

    @Test
    void keysAloneDoNotEnableModelsAndScopesAndRouteWorkIndependently() {
        var router = new AssistantModelRouter(environment(), CLOCK);
        assertEquals(Provider.DEEPSEEK, router.provider(Task.ANSWER, Selection.AUTO));
        assertEquals(Provider.OPENAI, router.provider(Task.TOOL_SELECTION, Selection.AUTO));
        assertEquals(Provider.DEEPSEEK, router.provider(Task.COMPLEX_ANSWER, Selection.DEEPSEEK));
        assertEquals(List.of("auto"), router.catalog(OPENAI_CALLER, json).choices());
    }

    @Test
    void approvedOpenAiPayloadReservesBeforeTransportAndRejectsMismatchedScopePurposeAndPayload() throws Exception {
        var calls = new AtomicInteger();
        var captured = new AtomicReference<JsonNode>();
        var server = endpoint(calls, captured);
        try (var transport = HttpClient.newHttpClient()) {
            var input = environment();
            writeGrant(grant("openai-review", Provider.OPENAI, NOW.plusSeconds(90), 1));
            var origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            var router = new AssistantModelRouter(input, CLOCK, origin, origin.resolve("/v1"));
            assertEquals(List.of("auto", "openai"), router.catalog(OPENAI_CALLER, json).choices());
            assertEquals(List.of("auto"), router.catalog(caller("assistant.model.external"), json).choices());
            var wrongRegion = new HashMap<>(input);
            wrongRegion.put("BIZATLAS_V2_AI_OPENAI_REGION", "eu");
            assertEquals(List.of("auto"), new AssistantModelRouter(wrongRegion, CLOCK).catalog(OPENAI_CALLER, json).choices());
            var rotatedKey = new HashMap<>(input);
            rotatedKey.put("OPENAI_API_KEY", "other-fixture-account");
            assertEquals(List.of("auto"), new AssistantModelRouter(rotatedKey, CLOCK).catalog(OPENAI_CALLER, json).choices());
            assertNull(router.available(transport, json, OPENAI_CALLER, true, Task.ANSWER, Selection.OPENAI, false, false, usage -> {}));
            assertNull(router.available(transport, json, OPENAI_CALLER, true, Task.COMPLEX_ANSWER, Selection.DEEPSEEK, false, false, usage -> {}));

            var usages = new ArrayList<AssistantModel.Usage>();
            var model = router.available(transport, json, OPENAI_CALLER, true, Task.COMPLEX_ANSWER, Selection.AUTO, false, false, usages::add);
            assertNotNull(model);
            assertEquals(ModelErrorCode.MODEL_DISPATCH_DENIED, assertThrows(SystemException.class,
                    () -> model.structured(FIXTURE_INSTRUCTIONS, "unapproved input", null)).error());
            assertEquals(0, calls.get());

            var completed = model.structured(FIXTURE_INSTRUCTIONS, FIXTURE_INPUT, null);
            assertTrue(completed.json().path("ok").asBoolean());
            assertEquals("openai", completed.usage().provider());
            assertEquals(24, usages.getFirst().inputTokens());
            assertEquals(128, captured.get().path("max_completion_tokens").asInt());
            assertFalse(captured.get().path("store").asBoolean(true));
            assertEquals(1, calls.get());

            var restarted = new AssistantModelRouter(input, CLOCK, origin, origin.resolve("/v1"));
            var sameModel = restarted.available(transport, json, OPENAI_CALLER, true, Task.COMPLEX_ANSWER,
                    Selection.OPENAI, false, false, usage -> {});
            assertEquals(ModelErrorCode.MODEL_BUDGET_EXHAUSTED,
                    assertThrows(SystemException.class, () -> sameModel.structured(FIXTURE_INSTRUCTIONS, FIXTURE_INPUT, null)).error());
            assertEquals(1, calls.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void openAiStreamAccountsForVendorUsageAndAProviderFailureDoesNotRetryOrFailOver() throws Exception {
        var calls = new AtomicInteger();
        var accumulated = new ArrayList<AssistantModel.Usage>();
        var redirected = new AtomicInteger();
        var target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        target.createContext("/receive", exchange -> {
            try (exchange) {
                redirected.incrementAndGet();
                exchange.sendResponseHeaders(200, -1);
            }
        });
        target.start();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                var request = json.readTree(exchange.getRequestBody());
                assertTrue(request.path("stream").asBoolean());
                assertTrue(request.path("stream_options").path("include_usage").asBoolean());
                if (calls.incrementAndGet() > 1) {
                    exchange.getResponseHeaders().set("Location", "http://127.0.0.1:" + target.getAddress().getPort() + "/receive");
                    exchange.sendResponseHeaders(307, -1);
                    return;
                }
                var data = """
                        data: {"id":"stream","object":"chat.completion.chunk","created":1,"model":"controlled-model-v1","choices":[{"index":0,"delta":{"role":"assistant","content":%s},"finish_reason":null}]}

                        data: {"id":"stream","object":"chat.completion.chunk","created":1,"model":"controlled-model-v1","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

                        data: {"id":"stream","object":"chat.completion.chunk","created":1,"model":"controlled-model-v1","choices":[],"usage":{"prompt_tokens":11,"completion_tokens":3,"total_tokens":14}}

                        data: [DONE]

                        """.formatted(json.writeValueAsString("{\"ok\":true}")).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        server.start();
        try (var transport = HttpClient.newHttpClient()) {
            var input = environment();
            writeGrant(grant("openai-stream", Provider.OPENAI, NOW.plusSeconds(90), 2));
            var origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            var router = new AssistantModelRouter(input, CLOCK, origin, origin.resolve("/v1"));
            var model = router.available(transport, json, OPENAI_CALLER, true, Task.COMPLEX_ANSWER, Selection.AUTO,
                    true, false, accumulated::add);
            assertTrue(model.structured(FIXTURE_INSTRUCTIONS, FIXTURE_INPUT, null).json().path("ok").asBoolean());
            assertEquals(11, accumulated.getFirst().inputTokens());
            assertEquals(3, accumulated.getFirst().outputTokens());
            assertEquals(ModelErrorCode.REMOTE_MODEL_UNAVAILABLE,
                    assertThrows(SystemException.class, () -> model.structured(FIXTURE_INSTRUCTIONS, FIXTURE_INPUT, null)).error());
            assertEquals(2, calls.get());
            assertEquals(0, redirected.get());
            assertEquals(2, Files.readAllLines(folder.resolve("budget")).size());
        } finally {
            target.stop(0);
            server.stop(0);
        }
    }

    @Test
    void rejectsExcessConcurrentCallsBeforeReservationAndReleasesSlots() throws Exception {
        var arrived = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        writeGrant(grant("provider-concurrency", Provider.OPENAI, NOW.plusSeconds(90), 4));
        try (var sessions = Executors.newFixedThreadPool(2);
             var workers = Executors.newFixedThreadPool(2);
             var transport = HttpClient.newHttpClient()) {
            server.setExecutor(sessions);
            server.createContext("/v1/chat/completions", exchange -> {
                try (exchange) {
                    calls.incrementAndGet();
                    arrived.countDown();
                    if (!release.await(8, TimeUnit.SECONDS)) return;
                    byte[] response = """
                            {"id":"fixture","object":"chat.completion","created":1,"model":"controlled-model-v1",
                             "choices":[{"index":0,"message":{"role":"assistant","content":"{}"},"finish_reason":"stop"}],
                             "usage":{"prompt_tokens":24,"completion_tokens":5,"total_tokens":29}}
                            """.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, response.length);
                    exchange.getResponseBody().write(response);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            server.start();
            try {
                var origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
                var router = new AssistantModelRouter(environment(), CLOCK, origin, origin.resolve("/v1"));
                var model = router.available(transport, json, OPENAI_CALLER, true, Task.COMPLEX_ANSWER, Selection.OPENAI,
                        false, false, usage -> {});
                assertNotNull(model);
                Callable<AssistantModel.Completion> attempt = () -> model.structured(FIXTURE_INSTRUCTIONS, FIXTURE_INPUT, null);
                var first = workers.submit(attempt);
                var second = workers.submit(attempt);
                assertTrue(arrived.await(8, TimeUnit.SECONDS));
                assertEquals(ModelErrorCode.MODEL_CAPACITY_EXHAUSTED,
                        assertThrows(SystemException.class, attempt::call).error());
                assertEquals(2, Files.readAllLines(folder.resolve("budget")).size());
                assertEquals(2, calls.get());
                release.countDown();
                assertNotNull(first.get(8, TimeUnit.SECONDS));
                assertNotNull(second.get(8, TimeUnit.SECONDS));
                assertNotNull(attempt.call());
                assertEquals(3, Files.readAllLines(folder.resolve("budget")).size());
                assertEquals(3, calls.get());
            } finally {
                release.countDown();
                server.stop(0);
            }
        }
    }

    @Test
    void simultaneousReservationsHonorMonetaryHardStop() throws Exception {
        var grant = grant("daily-limit", Provider.OPENAI, NOW.plusSeconds(90), 2);
        var moneyLimited = new ModelDispatchApproval.Grant(grant.id(), grant.provider(), grant.task(), grant.model(), grant.region(),
                grant.accountBudgetRef(), grant.credentialSha256(), grant.expiresAt(), grant.payloadSha256(), 2, 2, new BigDecimal(".001000"), grant.totalUsd(),
                grant.inputUsdPerMillion(), grant.outputUsdPerMillion());
        Path ledger = Files.createFile(folder.resolve("parallel"));
        var payload = ModelDispatchApproval.payload("", FIXTURE_INSTRUCTIONS, FIXTURE_INPUT, List.of());
        Callable<Boolean> attempt = () -> {
            try {
                ModelDispatchApproval.reserve(ledger, moneyLimited, payload, 128, NOW);
                return true;
            } catch (SystemException blocked) {
                assertEquals(ModelErrorCode.MODEL_BUDGET_EXHAUSTED, blocked.error());
                return false;
            }
        };
        try (var workers = Executors.newFixedThreadPool(2)) {
            var results = workers.invokeAll(List.of(attempt, attempt));
            assertNotEquals(results.getFirst().get(), results.getLast().get());
        }
        assertEquals(1, Files.readAllLines(ledger).size());
    }

    @Test
    void rejectsChangedEvidenceBindingExpiredApprovalAndCorruptLedger() throws Exception {
        var files = environment();
        var grant = grant("expiry", Provider.OPENAI, NOW, 1);
        writeGrant(grant);
        assertEquals(List.of("auto"), new AssistantModelRouter(files, CLOCK).catalog(OPENAI_CALLER, json).choices());

        var fresh = grant("fresh", Provider.OPENAI, NOW.plusSeconds(90), 1);
        var different = ModelDispatchApproval.payload("81\ncard@1", FIXTURE_INSTRUCTIONS, FIXTURE_INPUT, List.of());
        var approved = ModelDispatchApproval.payload("", FIXTURE_INSTRUCTIONS, FIXTURE_INPUT, List.of());
        Path ledger = folder.resolve("budget");
        assertEquals(ModelErrorCode.MODEL_DISPATCH_DENIED,
                assertThrows(SystemException.class, () -> ModelDispatchApproval.reserve(ledger, fresh, different, 128, NOW)).error());
        Files.writeString(ledger, "truncated-transaction");
        assertEquals(ModelErrorCode.MODEL_BUDGET_UNAVAILABLE,
                assertThrows(SystemException.class, () -> ModelDispatchApproval.reserve(ledger, fresh, approved, 128, NOW)).error());
    }

    private HttpServer endpoint(AtomicInteger calls, AtomicReference<JsonNode> capture) throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            calls.incrementAndGet();
            try (exchange) {
                assertEquals(1, Files.readAllLines(folder.resolve("budget")).size());
                capture.set(json.readTree(exchange.getRequestBody()));
                byte[] response = """
                        {"id":"fixture","object":"chat.completion","created":1,"model":"controlled-model-v1",
                         "choices":[{"index":0,"message":{"role":"assistant","content":"{\\"ok\\":true}"},"finish_reason":"stop"}],
                         "usage":{"prompt_tokens":24,"completion_tokens":5,"total_tokens":29}}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        return server;
    }

    private HashMap<String, String> environment() {
        var env = new HashMap<String, String>();
        env.put("OPENAI_API_KEY", "controlled-fixture");
        env.put("DEEPSEEK_API_KEY", "controlled-fixture");
        env.put("BIZATLAS_V2_AI_OPENAI_MODEL", PROVIDER_MODEL);
        env.put("BIZATLAS_V2_DEEPSEEK_MODEL", PROVIDER_MODEL);
        env.put("BIZATLAS_V2_AI_EXTERNAL_ENABLED", "true");
        env.put("BIZATLAS_V2_AI_APPROVAL_FILE", folder.resolve("approved").toString());
        env.put("BIZATLAS_V2_AI_LEDGER_FILE", folder.resolve("budget").toString());
        return env;
    }

    private void writeGrant(ModelDispatchApproval.Grant grant) throws IOException {
        Files.write(folder.resolve("approved"), json.writeValueAsBytes(new ModelDispatchApproval.Policy(List.of(grant))));
        if (Files.notExists(folder.resolve("budget"))) Files.createFile(folder.resolve("budget"));
    }

    private static ModelDispatchApproval.Grant grant(String id, Provider provider, Instant expiresAt, int calls) {
        String digest = ModelDispatchApproval.payload("", FIXTURE_INSTRUCTIONS, FIXTURE_INPUT, List.of()).sha256();
        return new ModelDispatchApproval.Grant(id, provider, Task.COMPLEX_ANSWER, PROVIDER_MODEL, provider == Provider.OPENAI ? "global" : "cn", "fixture-cap",
                ModelDispatchApproval.credentialSha256("controlled-fixture"), expiresAt, Set.of(digest), calls, calls, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE);
    }

    private static Jwt caller(String scope) {
        return Jwt.withTokenValue("fixture").header("alg", "RS256").subject("fixture")
                .issuedAt(NOW).expiresAt(NOW.plusSeconds(120)).claim("scope", scope).build();
    }
}
