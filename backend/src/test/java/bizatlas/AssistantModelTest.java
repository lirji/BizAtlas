package bizatlas;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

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
                    "choices", List.of(Map.of("message", Map.of("content", "{\"findings\":[]}"))),
                    "usage", Map.of("prompt_tokens", 31, "completion_tokens", 5)));
            try (request) {
                request.sendResponseHeaders(200, bytes.length);
                request.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var model = new AssistantModel(json, "OPENAI_COMPATIBLE", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                    "test-model", "loopback-fixture-token", false, 6, 1);
            var output = model.generate("依据及输出约束", "用户问题及许可上下文");
            assertEquals("{\"findings\":[]}", output.output());
            assertEquals(31, output.usage().inputTokens());
            assertEquals(5, output.usage().outputTokens());
            assertEquals("Bearer loopback-fixture-token", auth.get());
            var request = json.readTree(body.get());
            assertEquals("test-model", request.path("model").asText());
            assertEquals("json_object", request.path("response_format").path("type").asText());
            assertEquals("system", request.path("messages").path(0).path("role").asText());
            assertFalse(request.path("stream").asBoolean());
        } finally {
            server.stop(0);
        }
    }

    @Test void externalProviderRequiresDeploymentApprovalAndHttps() {
        var json = JsonMapper.builder().build();
        var disabled = new AssistantModel(json, "OPENAI_COMPATIBLE", "https://provider.example/v1", "test-model", "", false, 6, 1);
        assertEquals(AssistantModel.Availability.EXTERNAL_DISABLED, disabled.status().availability());
        assertThrows(AssistantModel.Failure.class, disabled::probe);
        var insecure = new AssistantModel(json, "OPENAI_COMPATIBLE", "http://provider.example/v1", "test-model", "", true, 6, 1);
        assertEquals(AssistantModel.Availability.INVALID_CONFIGURATION, insecure.status().availability());
    }
}
