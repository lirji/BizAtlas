package bizatlas.v2.assistant;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;

/** 通过已授权的精确目录验证模型路由，引用和摘要始终来自目录的版本化回执。 */
public final class ReferenceAssistant {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PROMPT_VERSION = "reference-intent-v1";
    private static final int MAX_RESPONSE_BYTES = 32 * 1024;

    private ReferenceAssistant() {}

    /** 从标准输入接收问题，减少命令审计和进程参数中的内容暴露。 */
    public static void main(String[] args) throws Exception {
        if (args.length == 1 && "serve".equals(args[0])) {
            AssistantHttpRuntime.serve();
            return;
        }
        if (args.length == 1 && "mcp".equals(args[0])) {
            McpStdioRuntime.serve();
            return;
        }
        if (args.length == 4 && "graph".equals(args[0])) {
            GraphReference.answer(args[1], args[2], args[3]);
            return;
        }
        if (args.length == 4 && "explain-graph".equals(args[0])) {
            GraphExplanation.answer(args[1], args[2], args[3]);
            return;
        }
        if (args.length == 5 && "calculate".equals(args[0])) {
            ReferenceFormula.calculate(args[1], args[2], args[3], args[4]);
            return;
        }
        if (args.length != 2 || !args[0].matches("[1-9][0-9]{0,8}")
                || args[1].length() > 191 || !args[1].matches("module(\\.[a-z][a-z0-9-]*){2,}")) {
            throw new IllegalArgumentException("需要精确发行编号和模块键，问题从标准输入读取");
        }
        String question = question();
        var http = transport();
        var catalogOrigin = localOrigin("BIZATLAS_V2_AI_CATALOG_ORIGIN", "http://127.0.0.1:18812");
        var module = loadModule(http, catalogOrigin, Integer.parseInt(args[0]), args[1]);
        var modelOrigin = localOrigin("BIZATLAS_V2_AI_OLLAMA_ORIGIN", "http://127.0.0.1:11434");
        var model = new LocalIntentModel(http, modelOrigin, JSON);
        String context = JSON.writeValueAsString(Map.of("question", question, "title", module.title(),
                "topic", module.topic(), "summary", module.summary()));
        var verdict = model.classify(prompt(PROMPT_VERSION), context);
        System.out.println(JSON.writeValueAsString(new Receipt(PROMPT_VERSION, module, verdict)));
    }

    static String question() throws Exception {
        return question(boundedUtf8(System.in, 2400));
    }

    static String question(String input) {
        String question = input == null ? "" : input.strip();
        if (question.isBlank() || question.length() > 500) {
            throw new IllegalArgumentException("问题须为 1 到 500 字");
        }
        return question;
    }

    /** 下游读取沿同一回环调用约定，禁止重定向携带调用者凭据。 */
    public static HttpClient transport() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    static String prompt(String version) throws Exception {
        try (var resource = ReferenceAssistant.class.getResourceAsStream("/prompts/" + version + ".txt")) {
            if (resource == null) {
                throw new IllegalStateException("缺少固定版本提示模板");
            }
            return boundedUtf8(resource, 4096);
        }
    }

    private static Module loadModule(HttpClient client, URI origin, int sequence, String key) throws Exception {
        String token = System.getenv("BIZATLAS_V2_AI_CATALOG_BEARER");
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("需要参考目录读取令牌");
        }
        var uri = origin.resolve("/api/v2/catalog/releases/" + sequence + "/modules/" + key);
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5))
                .header("Authorization", "Bearer " + token).GET().build();
        var reply = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var input = reply.body()) {
            if (reply.statusCode() != 200) {
                throw new IllegalStateException("精确目录读取失败，HTTP " + reply.statusCode());
            }
            var result = JSON.readValue(boundedUtf8(input, MAX_RESPONSE_BYTES), Module.class);
            if (result == null || result.sequence() != sequence || !key.equals(result.moduleKey())
                    || result.sourceSha256() == null || !result.sourceSha256().matches("[a-f0-9]{64}")
                    || result.title() == null || result.topic() == null || result.summary() == null
                    || result.title().length() > 240 || result.topic().length() > 150 || result.summary().length() > 2000) {
                throw new IllegalStateException("目录回执与请求的精确来源不一致");
            }
            return result;
        }
    }

    /** 在解析文本回执前限定读取字节。 */
    public static String boundedUtf8(InputStream stream, int limit) throws IOException {
        byte[] bytes = stream.readNBytes(limit + 1);
        if (bytes.length > limit) {
            throw new IllegalArgumentException("输入超出本地参考分析的容量");
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /** 回放进程只向已配置的回环地址转发合法凭据。 */
    public static URI localOrigin(String name, String defaultValue) {
        var origin = URI.create(System.getenv().getOrDefault(name, defaultValue));
        if (!"http".equals(origin.getScheme()) || !"127.0.0.1".equals(origin.getHost())
                || origin.getPort() < 1 || origin.getPort() > 65535 || origin.getRawUserInfo() != null
                || origin.getQuery() != null || origin.getFragment() != null
                || !(origin.getPath().isEmpty() || "/".equals(origin.getPath()))) {
            throw new IllegalArgumentException("参考模型演练仅接受有端口的回环服务");
        }
        return origin;
    }

    /** 对齐权威知识的无符号数据库编号及规范文本编码。 */
    public static boolean validExactNumber(String input) {
        return input != null && input.matches("[1-9][0-9]{0,9}") && Long.parseLong(input) <= 0xffff_ffffL;
    }

    record Module(int sequence, String sourceSha256, String topic, String moduleKey, String title, String summary) {}
    record Receipt(String promptVersion, Module reference, LocalIntentModel.Verdict model) {}
}
