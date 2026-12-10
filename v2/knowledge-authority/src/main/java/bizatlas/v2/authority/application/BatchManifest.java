package bizatlas.v2.authority.application;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.BiFunction;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.SystemException;
import bizatlas.contract.error.ValidationException;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.PublicationErrorCode;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 校验送审传输结构，保留工作区基准和需要逐项定位的输入错误。 */
record BatchManifest(long base, long candidate, byte[] sha, Counts counts, List<Issue> issues, JsonNode document) {
    static final int MAX_PAYLOAD_BYTES = 8 * 1024 * 1024;
    private static final int MAX_ISSUES = 100;
    private static final int MAX_SECTION_ITEMS = 1_000;
    private static final int SCHEMA_VERSION = 1;

    static BatchManifest inspect(ObjectMapper json, byte[] payload) {
        if (payload.length == 0 || payload.length > MAX_PAYLOAD_BYTES) {
            throw new BusinessException(PublicationErrorCode.INVALID_BATCH);
        }
        JsonNode root;
        try {
            var text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(payload)).toString();
            root = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(text);
        } catch (JacksonException | CharacterCodingException invalid) {
            throw new BusinessException(PublicationErrorCode.INVALID_BATCH);
        }
        if (root == null || !root.isObject() || !root.path("schemaVersion").isIntegralNumber()
                || !root.path("schemaVersion").canConvertToInt()
                || root.path("schemaVersion").asLong(0) != SCHEMA_VERSION) {
            throw new BusinessException(PublicationErrorCode.INVALID_BATCH);
        }
        var issues = new ArrayList<Issue>();
        long base = sequence(root.path("baseRelease"), "baseRelease", issues);
        long candidate = sequence(root.path("candidateRelease"), "candidateRelease", issues);
        if (candidate <= base) issue(issues, "candidateRelease", IssueCode.INVALID_SEQUENCE);
        var sources = root.path("sources");
        var taxonomy = root.path("taxonomy");
        if (!sources.isObject() || sources.size() > MAX_SECTION_ITEMS) {
            issue(issues, "sources", IssueCode.INVALID_SECTION);
        } else {
            sources.properties().forEach(entry -> {
                if (!entry.getValue().isObject() || !entry.getKey().startsWith("src.")
                        || !exact(entry.getKey() + "@1")) {
                    issue(issues, "sources." + entry.getKey(), IssueCode.INVALID_ITEM);
                }
            });
        }
        if (!(taxonomy.isNull() || taxonomy.isObject() && taxonomy.path("terms").isArray())
                || !root.path("catalog").path("topics").isObject() || root.path("catalog").path("topics").isEmpty()
                || !root.path("design").isObject()) {
            issue(issues, "taxonomy/catalog/design", IssueCode.INVALID_SECTION);
        }
        var cards = root.path("cards");
        var relations = root.path("relations");
        var packages = root.path("packages");
        var media = root.path("media");
        entries(cards, "cards", issues, (node, path) -> card(node, path, issues));
        entries(relations, "relations", issues, (node, path) -> relation(node, path, issues));
        entries(packages, "packages", issues, (node, path) -> reference(node, path, issues));
        entries(media, "media", issues, (node, path) -> media(node, candidate, path, issues));
        if (cards.isEmpty() && relations.isEmpty() && packages.isEmpty() && sources.isEmpty()) {
            issue(issues, "$", IssueCode.EMPTY_BATCH);
        }
        return new BatchManifest(base, candidate, digest(payload),
                new Counts(cards.size(), sources.size(), relations.size(), packages.size(), media.size()), List.copyOf(issues), root);
    }

    private static String card(JsonNode node, String path, List<Issue> issues) {
        var card = node.path("card");
        String reference = reference(card, path + ".card", issues);
        if (!reference.equals(node.path("ref").asString("")) || !node.path("body").isObject()
                || !node.path("body").equals(card.path("body")) || !card.path("title").isString()
                || !card.path("type").isString() || !card.path("classification").isObject()) {
            issue(issues, path, IssueCode.INVALID_ITEM);
        }
        var claims = card.path("claims");
        for (int index = 0; index < claims.size(); index++) {
            checkEvidence(claims.path(index), "level", path + ".card.claims[" + index + "]", issues);
        }
        return card.path("id").asString("");
    }

    private static String relation(JsonNode node, String path, List<Issue> issues) {
        reference(node, path, issues);
        if (!exact(node.path("source").asString("")) || !exact(node.path("target").asString(""))) {
            issue(issues, path, IssueCode.INVALID_ITEM);
        }
        checkEvidence(node, "evidenceLevel", path, issues);
        return node.path("id").asString("");
    }

    private static String media(JsonNode node, long release, String path, List<Issue> issues) {
        String identity = node.path("knowledgeId").asString("") + "@" + node.path("version").asString("");
        String asset = node.path("assetId").asString("");
        if (!exact(identity) || asset.isBlank() || asset.length() > 191
                || !node.path("sequence").isIntegralNumber() || node.path("sequence").asLong(0) != release
                || !node.path("sha256").asString("").matches("[0-9a-f]{64}")) {
            issue(issues, path, IssueCode.INVALID_ITEM);
        }
        return identity + "/" + asset;
    }

    private static void checkEvidence(JsonNode node, String field, String path, List<Issue> issues) {
        String level = node.path(field).asString("");
        if (!level.equals("E0") && !level.equals("E1")) {
            issue(issues, path + "." + field, IssueCode.INVALID_EVIDENCE);
        }
    }

    private static String reference(JsonNode node, String path, List<Issue> issues) {
        String value = node.path("id").asString("") + "@" + node.path("version").asString("");
        if (!node.path("version").isIntegralNumber() || !exact(value)) {
            issue(issues, path, IssueCode.INVALID_ITEM);
        }
        return value;
    }

    private static void entries(JsonNode node, String section, List<Issue> issues,
                                BiFunction<JsonNode, String, String> validate) {
        if (!node.isArray() || node.size() > MAX_SECTION_ITEMS) {
            issue(issues, section, IssueCode.INVALID_SECTION);
            return;
        }
        var distinct = new HashSet<String>();
        for (int index = 0; index < node.size(); index++) {
            String path = section + "[" + index + "]";
            if (!distinct.add(validate.apply(node.path(index), path))) {
                issue(issues, path, IssueCode.DUPLICATE_ITEM);
            }
        }
    }

    private static long sequence(JsonNode node, String path, List<Issue> issues) {
        try {
            if (node.isIntegralNumber()) return ExactKnowledge.parseNumber(node.asString(""));
        } catch (ValidationException invalid) {
            issue(issues, path, IssueCode.INVALID_SEQUENCE);
            return 0;
        }
        issue(issues, path, IssueCode.INVALID_SEQUENCE);
        return 0;
    }

    private static boolean exact(String reference) {
        try {
            ExactKnowledge.parseReference(1, reference);
            return true;
        } catch (ValidationException invalid) {
            return false;
        }
    }

    private static byte[] digest(byte[] payload) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(payload);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new SystemException(PublicationErrorCode.UNAVAILABLE, PublicationErrorCode.UNAVAILABLE.message(), unavailable);
        }
    }

    private static void issue(List<Issue> issues, String path, IssueCode code) {
        if (issues.size() < MAX_ISSUES) issues.add(new Issue(path, code.code));
    }

    record Counts(int cards, int sources, int relations, int packages, int media) {}
    record Issue(String path, String code) {}

    private enum IssueCode {
        INVALID_SEQUENCE("INVALID_SEQUENCE"), INVALID_SECTION("INVALID_SECTION"), INVALID_ITEM("INVALID_ITEM"),
        DUPLICATE_ITEM("DUPLICATE_ITEM"), INVALID_EVIDENCE("INVALID_EVIDENCE"), EMPTY_BATCH("EMPTY_BATCH");

        private final String code;

        IssueCode(String code) {
            this.code = code;
        }
    }
}
