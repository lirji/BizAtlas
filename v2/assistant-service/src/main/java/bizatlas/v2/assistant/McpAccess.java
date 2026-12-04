package bizatlas.v2.assistant;

import bizatlas.contract.error.ValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/** 一条 STDIO 会话只使用一个调用者的凭据，避免工具组合跨主体披露。 */
final class McpAccess {
    private static final Logger AUDIT = LoggerFactory.getLogger("bizatlas.v2.assistant.mcp.audit");
    private static final String UNVERIFIED = "unverified";
    private final String bearer;
    private final String principalDigest;

    McpAccess(ObjectMapper json) {
        bearer = configuredBearer(System.getenv("BIZATLAS_V2_MCP_BEARER"),
                System.getenv("BIZATLAS_V2_AI_GRAPH_BEARER"), System.getenv("BIZATLAS_V2_AI_FORMULA_BEARER"));
        principalDigest = fingerprint(json, bearer);
    }

    /** 专用入口优先，兼容旧命令只在没有混用两张令牌时提供同一凭据。 */
    static String configuredBearer(String dedicated, String graph, String formula) {
        if (dedicated != null && !dedicated.isBlank()) return dedicated;
        var legacy = List.of(graph == null ? "" : graph, formula == null ? "" : formula).stream()
                .filter(value -> !value.isBlank()).distinct().toList();
        if (legacy.size() > 1) throw new ValidationException(AssistantErrorCode.MCP_TOKEN_CONFLICT);
        return legacy.isEmpty() ? null : legacy.getFirst();
    }

    String bearer() {
        return bearer;
    }

    /** 读成功意味着服务端已经验签，审计只使用摘要和信任边界内的工具名。 */
    void audit(String tool, boolean accepted) {
        AUDIT.info("tool={} outcome={} principal={}", tool, accepted ? "allowed" : "denied",
                accepted ? principalDigest : UNVERIFIED);
    }

    private static String fingerprint(ObjectMapper json, String token) {
        if (token == null || token.length() > 16_384) return UNVERIFIED;
        var segments = token.split("\\.", -1);
        if (segments.length != 3) return UNVERIFIED;
        try {
            var payload = json.readTree(Base64.getUrlDecoder().decode(segments[1]));
            var issuer = payload.path("iss").asString("");
            var subject = payload.path("sub").asString("");
            if (issuer.isBlank() || subject.isBlank()) return UNVERIFIED;
            // 长度界定同时保留发行者和主体，避免不同发行者的相同 sub 混在一起。
            var key = issuer.length() + ":" + issuer + subject;
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (JacksonException | IllegalArgumentException invalid) {
            return UNVERIFIED;
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
