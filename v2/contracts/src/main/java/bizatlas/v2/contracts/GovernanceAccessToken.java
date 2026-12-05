package bizatlas.v2.contracts;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.contract.error.ValidationException;
import tools.jackson.databind.ObjectMapper;

/** 从当前部署的回环发行者续签独立客户端身份，常驻处理不接收浏览器或人工令牌。 */
public final class GovernanceAccessToken implements AutoCloseable {
    private static final int MAX_TOKEN_RESPONSE_BYTES = 16 * 1024;
    private static final int MIN_TOKEN_LIFETIME_SECONDS = 30;
    private static final int REFRESH_MARGIN_SECONDS = 15;

    private final ObjectMapper json;
    private final HttpClient client;
    private final Clock clock;
    private final HttpRequest request;
    private final Set<String> scopes;
    private Token current;

    /** 发行地址沿用服务已配置且受信任的回环 OIDC，限制凭据只能发给该项目的固定端点。 */
    public GovernanceAccessToken(ObjectMapper json, URI issuer, String clientId, String secret, List<String> scopes) {
        this(json, issuer, clientId, secret, scopes, Clock.systemUTC());
    }

    GovernanceAccessToken(ObjectMapper json, URI issuer, String clientId, String secret, List<String> scopes, Clock clock) {
        if (!"http".equals(issuer.getScheme()) || !"127.0.0.1".equals(issuer.getHost()) || issuer.getPort() < 1
                || issuer.getRawUserInfo() != null || issuer.getRawQuery() != null || issuer.getRawFragment() != null
                || issuer.getRawPath() == null || !issuer.getRawPath().matches("/realms/[a-zA-Z0-9_-]{1,64}")
                || !clientId.matches("[a-zA-Z0-9_-]{1,80}") || !secret.matches("[a-zA-Z0-9_-]{24,128}")) {
            throw new ValidationException(MessageErrorCode.PROJECTION_IDENTITY_INVALID);
        }
        this.json = json;
        this.scopes = Set.copyOf(scopes);
        this.clock = clock;
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        var basic = Base64.getEncoder().encodeToString((clientId + ":" + secret).getBytes(StandardCharsets.US_ASCII));
        var form = "grant_type=client_credentials&scope=" + URLEncoder.encode(String.join(" ", scopes), StandardCharsets.UTF_8);
        var endpoint = URI.create(issuer + "/protocol/openid-connect/token");
        request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(4))
                .header("Authorization", "Basic " + basic).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build();
    }

    /** 每个服务只续签一次。续签失败不使用旧令牌投影，也不推进消息位点。 */
    public synchronized String bearer() throws IOException, InterruptedException {
        var now = clock.instant();
        if (current != null && now.isBefore(current.refreshAt())) {
            return current.value();
        }
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            if (response.statusCode() != 200) {
                throw new InfrastructureException(MessageErrorCode.PROJECTION_TOKEN_UNAVAILABLE);
            }
            var bytes = body.readNBytes(MAX_TOKEN_RESPONSE_BYTES + 1);
            if (bytes.length > MAX_TOKEN_RESPONSE_BYTES) {
                throw new InfrastructureException(MessageErrorCode.PROJECTION_TOKEN_UNAVAILABLE);
            }
            var grant = json.readTree(bytes);
            var value = grant.path("access_token").asString("");
            var lifetime = grant.path("expires_in");
            var granted = List.of(grant.path("scope").asString("").split(" +"));
            if (!"Bearer".equalsIgnoreCase(grant.path("token_type").asString(""))
                    || !value.matches("[A-Za-z0-9._~-]{1,12000}")
                    || !lifetime.isIntegralNumber() || lifetime.asLong() < MIN_TOKEN_LIFETIME_SECONDS
                    || lifetime.asLong() > Duration.ofHours(24).toSeconds()
                    || !granted.containsAll(scopes)) {
                throw new InfrastructureException(MessageErrorCode.PROJECTION_TOKEN_UNAVAILABLE);
            }
            current = new Token(value, now.plusSeconds(lifetime.asLong() - REFRESH_MARGIN_SECONDS));
            return value;
        }
    }

    @Override
    public void close() {
        client.close();
    }

    /** 每次权威读取前取得当前身份，短期命令可传入自己的固定维护令牌。 */
    @FunctionalInterface
    public interface Source {
        String bearer() throws IOException, InterruptedException;
    }

    private record Token(String value, Instant refreshAt) {}
}
