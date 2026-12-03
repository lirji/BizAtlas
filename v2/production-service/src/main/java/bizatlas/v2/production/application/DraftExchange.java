package bizatlas.v2.production.application;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import bizatlas.contract.error.BusinessException;
import bizatlas.draft.DraftContent;
import bizatlas.draft.DraftContentRules;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 读取原有 v1 交换协议，并仅映射当前工作稿能无损承接的字段。 */
@Component
@ConditionalOnProperty(name = "bizatlas.production.draft-write-enabled", havingValue = "true")
class DraftExchange {
    static final int MAX_ROWS = 50;
    private static final int MAX_BYTES = 512 * 1024;
    private static final long MAX_REVISION = 0xffff_ffffL;
    private static final Pattern BATCH_ID = Pattern.compile("batch\\.[a-z][a-z0-9-]{0,183}");
    private static final Pattern COMMAND = Pattern.compile("[a-zA-Z0-9_-]{16,128}");
    private static final Pattern FENCE = Pattern.compile("(?ms)^(`{3}|~{3})json[ \\t]*\\R(.*?)^\\1[ \\t]*(?:\\R|$)");
    private static final Set<String> ENVELOPE = Set.of("batchId", "revision", "schemaVersion", "taxonomyVersion", "cards", "relations");
    private static final Set<String> DRAFT_CLASSIFICATION = Set.of("topic", "domain");
    private static final String SCHEMA_URI = "https://bizatlas.local/card";
    private static final String AUTHORED_PREFIX = "editor.";
    private static final String DESIGN_ADVICE = "DESIGN_ADVICE";
    private static final String UNVERIFIED = "E0";
    private static final HexFormat HEX = HexFormat.of();

    private final ObjectMapper json;
    private final Schema cardSchema;

    DraftExchange(ObjectMapper json) throws IOException {
        this.json = json;
        var card = new ClassPathResource("exchange/knowledge-card.schema.json").getContentAsString(StandardCharsets.UTF_8);
        this.cardSchema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12,
                builder -> builder.schemas(Map.of(SCHEMA_URI, card))).getSchema(SchemaLocation.of(SCHEMA_URI));
    }

    /** 保留上传原文用于审计，指纹则忽略围栏、键序和缩进差异。 */
    Input parse(byte[] bytes) {
        if (bytes.length == 0 || bytes.length > MAX_BYTES) throw failure(ImportErrorCode.SIZE);
        var raw = new String(bytes, StandardCharsets.UTF_8);
        if (!Arrays.equals(raw.getBytes(StandardCharsets.UTF_8), bytes) || raw.startsWith("\ufeff")) {
            throw failure(ImportErrorCode.UTF8);
        }
        try {
            var value = json.reader().with(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(exchangeText(raw));
            if (value == null || !value.isObject() || !Set.copyOf(value.propertyNames()).equals(ENVELOPE)) {
                throw failure(ImportErrorCode.ENVELOPE);
            }
            var schema = value.path("schemaVersion");
            if (!schema.isIntegralNumber() || !schema.canConvertToInt() || schema.asInt() != 1) {
                throw failure(ImportErrorCode.SCHEMA);
            }
            var revision = value.path("revision");
            var cards = value.path("cards");
            var relations = value.path("relations");
            if (!revision.isIntegralNumber() || !revision.canConvertToLong() || !value.path("batchId").isTextual()
                    || !value.path("taxonomyVersion").isTextual() || value.path("taxonomyVersion").asText().isBlank()
                    || !cards.isArray() || cards.isEmpty() || !relations.isArray() || cards.size() + relations.size() > MAX_ROWS) {
                throw failure(ImportErrorCode.ENVELOPE);
            }
            var batch = new BatchId(value.path("batchId").asText(), revision.asLong());
            return new Input(batch, raw, value, digest(canonical(value)));
        } catch (JacksonException invalid) {
            throw new BusinessException(ImportErrorCode.JSON, ImportErrorCode.JSON.message(), invalid);
        }
    }

    private static String exchangeText(String raw) {
        if (raw.stripLeading().startsWith("{")) return raw;
        var match = FENCE.matcher(raw);
        if (!match.find()) throw failure(ImportErrorCode.MARKDOWN_FENCE);
        var body = match.group(2);
        if (match.find()) throw failure(ImportErrorCode.MARKDOWN_FENCE);
        return body;
    }

    /** 指纹与 V1 一致，便于继续先前已导入条目的重复判定。 */
    String canonical(JsonNode node) {
        if (node.isObject()) {
            var values = new TreeMap<String, String>();
            node.properties().forEach(entry -> values.put(entry.getKey(), json.writeValueAsString(entry.getKey()) + ":" + canonical(entry.getValue())));
            return "{" + String.join(",", values.values()) + "}";
        }
        if (node.isArray()) return "[" + String.join(",", node.valueStream().map(this::canonical).toList()) + "]";
        return node.toString();
    }

    String schemaProblem(JsonNode card, String pointer) {
        var errors = cardSchema.validate(card);
        if (errors.isEmpty()) return null;
        var error = errors.getFirst();
        var location = pointer + error.getInstanceLocation();
        // 缺字段时校验器只指向父对象，追加协议字段才能直接定位需要修订的位置。
        if ("required".equals(error.getKeyword()) && error.getProperty() != null) {
            return location + "/" + error.getProperty().replace("~", "~0").replace("/", "~1");
        }
        return location;
    }

    /** 非普通工作稿信息保留在批次原文中，必须由编辑人员另行处理。 */
    boolean requiresGovernance(JsonNode card) {
        return card.path("version").asLong() != 1
                || card.has("applicability") || card.has("generation")
                || !DRAFT_CLASSIFICATION.containsAll(card.path("classification").propertyNames())
                || card.path("claims").valueStream().anyMatch(claim -> !UNVERIFIED.equals(claim.path("level").asText())
                    || claim.has("evidence") || !DESIGN_ADVICE.equals(claim.path("kind").asText())
                    || !claim.path("text").asText().equals(card.path("summary").asText()));
    }

    static boolean authoredId(String id) {
        return id.startsWith(AUTHORED_PREFIX);
    }

    DraftContent draft(JsonNode card) {
        var fields = new TreeMap<String, String>();
        card.path("body").properties().forEach(entry -> fields.put(entry.getKey(), entry.getValue().asText()));
        var classification = card.path("classification");
        return DraftContentRules.checked(new DraftContent(card.path("title").asText(), card.path("summary").asText(),
                card.path("scope").asText(), card.path("type").asText(), classification.path("topic").asText(),
                classification.path("domain").asText(), fields, List.of()));
    }

    static byte[] digest(String content) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException(missing);
        }
    }

    static String hex(byte[] content) {
        return HEX.formatHex(content);
    }

    static void commandKey(String key) {
        if (key == null || !COMMAND.matcher(key).matches()) throw failure(ImportErrorCode.COMMAND);
    }

    static BusinessException failure(ImportErrorCode reason) {
        return new BusinessException(reason);
    }

    /** 外部批次身份由编号和修订组成，作者、空间由服务端另行绑定。 */
    record BatchId(String batchId, long revision) {
        BatchId {
            if (batchId == null || !BATCH_ID.matcher(batchId).matches() || revision < 1 || revision > MAX_REVISION) {
                throw failure(ImportErrorCode.ENVELOPE);
            }
        }
    }

    record Input(BatchId key, String raw, JsonNode payload, byte[] digest) {}
}
