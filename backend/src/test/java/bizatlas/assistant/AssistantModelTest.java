package bizatlas.assistant;


import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

/** 兼容协议仅使用本机测试端点，不向真实外部模型发送资料。 */
class AssistantModelTest {
    @Test void openAiCompatibleParametersAndUsage() throws Exception {
        var json = JsonMapper.builder().build();
        var body = new AtomicReference<String>();
        var auth = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", request -> {
            body.set(new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            auth.set(request.getRequestHeaders().getFirst("Authorization"));
            byte[] bytes = json.writeValueAsBytes(Map.of(
                    "choices", List.of(Map.of("finish_reason", "stop", "message", Map.of("content", "{\"findings\":[]}"))),
                    "usage", Map.of("prompt_tokens", 31, "completion_tokens", 5)));
            try (request) {
                request.sendResponseHeaders(200, bytes.length);
                request.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var model = new AssistantModel(json, new AiProperties("OPENAI_COMPATIBLE", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                    "test-model", "loopback-fixture-token", "unused-deepseek-key", false, 6, 1, "none", true));
            var output = model.generate("依据及输出约束", "用户问题及许可上下文");
            assertEquals("{\"findings\":[]}", output.output());
            assertEquals(31, output.usage().inputTokens());
            assertEquals(5, output.usage().outputTokens());
            assertEquals("Bearer loopback-fixture-token", auth.get());
            var request = json.readTree(body.get());
            assertEquals("test-model", request.path("model").asText());
            assertEquals("none", request.path("reasoning_effort").asText());
            assertEquals("json_object", request.path("response_format").path("type").asText());
            assertEquals("system", request.path("messages").path(0).path("role").asText());
            assertFalse(request.path("stream").asBoolean());
        } finally {
            server.stop(0);
        }
    }

    @Test void externalProviderRequiresDeploymentApprovalAndHttps() {
        var json = JsonMapper.builder().build();
        var disabled = new AssistantModel(json, new AiProperties("OPENAI_COMPATIBLE", "https://provider.example/v1", "test-model", "", "", false, 6, 1, "", false));
        assertEquals(AssistantModel.Availability.EXTERNAL_DISABLED, disabled.status().availability());
        assertThrows(AssistantModel.Failure.class, disabled::probe);
        var insecure = new AssistantModel(json, new AiProperties("OPENAI_COMPATIBLE", "http://provider.example/v1", "test-model", "", "", true, 6, 1, "", false));
        assertEquals(AssistantModel.Availability.INVALID_CONFIGURATION, insecure.status().availability());
    }
    @Test void streamEmitsOnlyVisibleContentAndFinalUsage() throws Exception {
        var json = JsonMapper.builder().build();
        var captured = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", request -> {
            try (request) {
                captured.set(new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                request.sendResponseHeaders(200, 0);
                request.getResponseBody().write("""
                        : keepalive

                        data: {"choices":[{"delta":{"reasoning_content":"不对浏览器披露"}}]}

                        data: {"choices":[{"delta":{"content":"中文"}}]}

                        data: {"choices":[{"delta":{"content":"正文"},"finish_reason":"stop"}]}

                        data: {"choices":[],"usage":{"prompt_tokens":11,"completion_tokens":7}}

                        data: [DONE]

                        """.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8));
            }
        });
        server.start();
        var model = new AssistantModel(json, new AiProperties("OPENAI_COMPATIBLE", "http://127.0.0.1:" + server.getAddress().getPort(),
                "test-model", "", "", false, 6, 1, "", false));
        try {
            var fragments = new java.util.ArrayList<String>();
            var answer = model.stream("JSON", "问题", fragments::add);
            assertEquals(List.of("中文", "正文"), fragments);
            assertEquals("中文正文", answer.output());
            assertEquals(new AssistantModel.Usage(11, 7), answer.usage());
            var request = json.readTree(captured.get());
            assertTrue(request.path("stream").asBoolean());
            assertTrue(request.path("stream_options").path("include_usage").asBoolean());
        } finally {
            model.close();
            server.stop(0);
        }
    }

    @Test void streamDeadlineClosesStalledResponseAndReleasesSlot() throws Exception {
        var json = JsonMapper.builder().build();
        var clientFinished = new java.util.concurrent.CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", request -> {
            try (request) {
                request.sendResponseHeaders(200, 0);
                var output = request.getResponseBody();
                output.write(": warmup\n\n".getBytes(StandardCharsets.UTF_8));
                output.flush();
                try {
                    clientFinished.await(10, java.util.concurrent.TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        server.createContext("/models", request -> {
            try (request) {
                byte[] response = "{\"data\":[{\"id\":\"test-model\"}]}".getBytes(StandardCharsets.UTF_8);
                request.sendResponseHeaders(200, response.length);
                request.getResponseBody().write(response);
            }
        });
        server.start();
        var model = new AssistantModel(json, new AiProperties("OPENAI_COMPATIBLE", "http://127.0.0.1:" + server.getAddress().getPort(),
                "test-model", "", "", false, 3, 1, "", false));
        try {
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(7), () -> {
                var failure = assertThrows(AssistantModel.Failure.class, () -> model.stream("JSON", "问题", ignored -> {}));
                assertEquals(AssistantModel.Issue.MODEL_TIMEOUT, failure.issue);
            });
            clientFinished.countDown();
            assertTrue(model.probe());
        } finally {
            clientFinished.countDown();
            model.close();
            server.stop(0);
        }
    }

    @Test void deepSeekRequiresItsOwnKeyAndDeploymentApproval() {
        var json = JsonMapper.builder().build();
        var noKey = new AssistantModel(json, new AiProperties("DEEPSEEK", "", "deepseek-flash", "generic-key", "", true, 6, 1, "", false));
        assertEquals(AssistantModel.Availability.DISABLED, noKey.status().availability());
        var noPermission = new AssistantModel(json, new AiProperties("DEEPSEEK", "", "deepseek-flash", "", "fixture-key", false, 6, 1, "", false));
        assertEquals(AssistantModel.Availability.EXTERNAL_DISABLED, noPermission.status().availability());
        assertTrue(noPermission.status().external());
    }
}
