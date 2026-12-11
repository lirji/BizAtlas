package bizatlas.v2.search;

import bizatlas.contract.error.SystemException;
import bizatlas.contract.error.ValidationException;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 向量空间同时绑定供应商端点、实际模型、配置版本、维数及切片策略。 */
record SemanticEmbeddingProfile(URI origin, String model, String revision, int dimensions, String chunking) {
    static final String CHUNKING = "title-body-480-v1";
    static final String SECTION_CHUNKING = "title-section-480-v2";
    private static final Set<String> CHUNKINGS = Set.of(CHUNKING, "title-body-256-v1", SECTION_CHUNKING);
    private static final Map<String, Integer> MAX_DIMENSIONS = Map.of(
            "text-embedding-3-small", 1536, "text-embedding-3-large", 3072);
    private static final Pattern REVISION = Pattern.compile("[a-z0-9][a-z0-9.-]{0,63}");

    SemanticEmbeddingProfile {
        if (!MAX_DIMENSIONS.containsKey(model) || dimensions < 1 || dimensions > MAX_DIMENSIONS.get(model)
                || !REVISION.matcher(revision).matches() || !CHUNKINGS.contains(chunking)
                || origin.getHost() == null || origin.getUserInfo() != null || origin.getQuery() != null
                || origin.getFragment() != null || !origin.getPath().isEmpty() || !allowedEndpoint(origin)) {
            throw new ValidationException(SearchErrorCode.SEMANTIC_CONFIGURATION_INVALID);
        }
    }

    private static boolean allowedEndpoint(URI uri) {
        return ("https".equals(uri.getScheme()) && uri.getPort() == -1
                && ("api.openai.com".equals(uri.getHost()) || "eu.api.openai.com".equals(uri.getHost())))
                || ("http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost()) && uri.getPort() > 0);
    }

    String region() {
        return switch (origin.getHost()) {
            case "api.openai.com" -> "global";
            case "eu.api.openai.com" -> "eu";
            default -> "fixture";
        };
    }

    String digest() {
        return sha256(String.join("|", "openai", origin.toString(), model, revision, Integer.toString(dimensions), chunking));
    }

    static String sha256(String value) {
        return sha256(value.getBytes(StandardCharsets.UTF_8));
    }

    static String sha256(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException unavailable) {
            var error = SearchErrorCode.VECTOR_PROFILE_UNAVAILABLE;
            throw new SystemException(error, error.message(), unavailable);
        }
    }
}
