package bizatlas.v2.contracts.directory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import bizatlas.contract.error.ErrorCode;
import bizatlas.contract.error.ValidationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** 目录投影复用权威发行的当前访问判断。入口签发的 scope 仍由各资源服务验证。 */
public final class ReferenceDirectoryAccess {
    private static final String RELEASE_MEMBERSHIP = "/api/v2/knowledge/reference/releases/%d/memberships/verify";
    private static final String EMPTY_REFERENCES = "{\"references\":[]}";
    private static final Duration AUTHORITY_TIMEOUT = Duration.ofSeconds(3);
    private static final int MAX_RECEIPT_BYTES = 4096;
    private final URI authority;
    private final ObjectMapper json;
    private final HttpClient client;

    /** 受控目录的回环权威地址由运行环境提供，原独立工程验收沿用原有配置。 */
    public ReferenceDirectoryAccess(@Value("${BIZATLAS_V2_DIRECTORY_AUTHORITY_ORIGIN:}") String origin,
                                    ObjectMapper json) {
        this.authority = origin.isEmpty() ? null : authorityOrigin(origin);
        this.json = json;
        this.client = authority == null ? null : HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(1)).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    /** 空选集验证精确历史发行与当前成员资格。每次请求使用原凭据，由权威判断停用和撤权。 */
    public void require(int sequence, String bearer) {
        if (authority == null) {
            return;
        }
        if (sequence < 1) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        var request = HttpRequest.newBuilder(authority.resolve(RELEASE_MEMBERSHIP.formatted(sequence)))
                .timeout(AUTHORITY_TIMEOUT)
                .header("Authorization", "Bearer " + bearer)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(EMPTY_REFERENCES))
                .build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            var status = switch (response.statusCode()) {
                case 200 -> HttpStatus.OK;
                case 401 -> HttpStatus.UNAUTHORIZED;
                case 403 -> HttpStatus.FORBIDDEN;
                case 404 -> HttpStatus.NOT_FOUND;
                default -> HttpStatus.SERVICE_UNAVAILABLE;
            };
            if (status != HttpStatus.OK) {
                throw new ResponseStatusException(status);
            }
            if (response.body().length > MAX_RECEIPT_BYTES) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
            }
            var receipt = json.readTree(response.body());
            if (receipt == null || !receipt.path("sequence").isIntegralNumber()
                    || receipt.path("sequence").asLong() != sequence || !receipt.path("policyEpoch").isIntegralNumber()
                    || !receipt.path("members").isArray() || !receipt.path("members").isEmpty()) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, null, interrupted);
        } catch (IOException | JacksonException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, null, unavailable);
        }
    }

    private static URI authorityOrigin(String value) {
        final URI origin;
        try {
            origin = URI.create(value);
        } catch (IllegalArgumentException invalid) {
            throw new ValidationException(DirectoryConfigurationError.AUTHORITY_ORIGIN_INVALID);
        }
        if (!"http".equals(origin.getScheme()) || !"127.0.0.1".equals(origin.getHost())
                || origin.getPort() < 1 || origin.getPort() > 65535 || origin.getRawUserInfo() != null || origin.getRawQuery() != null || origin.getRawFragment() != null
                || !(origin.getRawPath().isEmpty() || "/".equals(origin.getRawPath()))) {
            throw new ValidationException(DirectoryConfigurationError.AUTHORITY_ORIGIN_INVALID);
        }
        return origin;
    }

    /** 运行配置错误仅说明地址约束，避免把部署输入回显到日志。 */
    private enum DirectoryConfigurationError implements ErrorCode {
        AUTHORITY_ORIGIN_INVALID;
        @Override public String code() { return "DIRECTORY_AUTHORITY_ORIGIN_INVALID"; }
        @Override public String message() { return "参考目录权威须使用明确的本机回环地址"; }
        @Override public FailureCategory category() { return FailureCategory.VALIDATION; }
    }
}
