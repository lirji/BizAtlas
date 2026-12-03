package bizatlas.knowledge;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import bizatlas.common.ApiError;
import bizatlas.identity.PolicyFence;

import static bizatlas.catalog.SearchText.normalize;
import static bizatlas.common.ContentDigest.sha256;
import static bizatlas.common.JsonFields.textField;
import static bizatlas.common.Rows.number;
import static bizatlas.common.Rows.row;
import static bizatlas.common.Rows.string;

/** 从单一发行和权限快照读取数据，关系、地图、搜索和交互共用投影。 */
@Service
public class AtlasRead {
    private static final long MAX_VERSION = 4_294_967_295L;
    private static final Pattern CARD_ID = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+");
    static final List<String> DIMENSIONS = List.of("domain", "industry", "terminal", "role", "mode", "type", "evidence", "source");
    private final AtlasMapper mapper;
    private final PublishedContentMapper published;
    private final PolicyFence policy;
    private final ObjectMapper json;
    private final JsonNode legacyOrderDesign;
    private final byte[] cursorKey = new byte[32];

    AtlasRead(AtlasMapper mapper, PublishedContentMapper published, PolicyFence policy, ObjectMapper json) throws IOException {
        this.mapper = mapper;
        this.published = published;
        this.policy = policy;
        this.json = json;
        try (var stream = new ClassPathResource("contract/verification/订单列表结构化示例.json").getInputStream()) {
            legacyOrderDesign = json.readTree(stream);
        }
        new SecureRandom().nextBytes(cursorKey);
    }

    /** 在同一事务读模型内生成一次响应，使用时仍检查当前账号权限。 */
    public <T> T open(String user, HttpServletRequest request, Function<View, T> action) {
        String key = request.getParameter("workspace");
        if (key != null && (key.length() > 191 || !key.matches("[a-z][a-z0-9.-]*"))) throw ApiError.invalid(KnowledgeErrorCode.INVALID_WORKSPACE_KEY);
        var channel = UsePurpose.fromCode(Objects.requireNonNullElse(request.getParameter("purpose"),
                UsePurpose.EXPLORATION.code())).channel();
        Long sequence = request.getParameter("release") == null ? null : version(request.getParameter("release"));
        String query = normalize(Objects.requireNonNullElse(request.getParameter("q"), ""));
        if (query.length() > 200) throw ApiError.invalid(KnowledgeErrorCode.QUERY_TOO_LONG);
        if (request.getParameter("profile") != null && !"card".equals(request.getParameter("profile"))) {
            throw ApiError.invalid(KnowledgeErrorCode.INVALID_BUSINESS_CONTEXT);
        }
        return policy.protect(epoch -> {
            var space = policy.require(user, key);
            var release = mapper.release(space.id(), channel.code(), sequence);
            if (release == null && sequence != null) throw ApiError.missing();
            return action.apply(new View(space, channel, release, request, user, epoch, query, sequence != null));
        });
    }

    /** 项目在调用方持有权限栅栏的事务内读取固定探索发行。 */
    public View projectView(PolicyFence.Access space, String login, long epoch, long sequence) {
        var release = mapper.release(space.id(), ReleaseChannel.EXPLORE.code(), sequence);
        if (release == null) throw ApiError.missing();
        return new View(space, ReleaseChannel.EXPLORE, release, null, login, epoch, "", true);
    }

    /** 编辑和安装在调用方的权限事务内使用同一头部，避免直接依赖查询 Mapper。 */
    public ReleaseHead exploreHead(long space) {
        var head = mapper.release(space, ReleaseChannel.EXPLORE.code(), null);
        return head == null ? null : new ReleaseHead(number(head, "id"), number(head, "taxonomyId"), number(head, "sequence"));
    }

    /** 目录绑定精确工作区和发行，供编辑校验及发行使用。 */
    public JsonNode catalogAt(long space, long manifest) {
        String catalog = mapper.catalog(manifest, space);
        return catalog == null ? null : json.readTree(catalog);
    }

    /** 安装新发行前从头部所属词表读取原始分类。 */
    public List<Map<String, Object>> taxonomyTerms(long taxonomy) {
        return mapper.terms(taxonomy);
    }

    public record ReleaseHead(long id, long taxonomyId, long sequence) {}

    public static String cardId(String id) {
        if (id.length() > 191 || !CARD_ID.matcher(id).matches()) throw ApiError.invalid(KnowledgeErrorCode.INVALID_KNOWLEDGE_ID);
        return id;
    }

    public static long version(String raw) {
        if (raw == null || !raw.matches("[1-9][0-9]{0,9}")) throw ApiError.invalid(KnowledgeErrorCode.VERSION_NOT_POSITIVE);
        long value = Long.parseLong(raw);
        if (value > MAX_VERSION) throw ApiError.invalid(KnowledgeErrorCode.VERSION_OUT_OF_RANGE);
        return value;
    }

    /** 兼容持久化的无符号发行号范围。 */
    public static boolean validVersion(long value) {
        return value > 0 && value <= MAX_VERSION;
    }

    /** 发布后插图的元数据，对外字段与历史响应一致。 */
    public record PublishedIllustration(String id, String caption, String alt, String reuse, String sourceUrl, String permissionNote) {}

    /** 使用同一权限事务重查历史回答的精确引用。 */
    public Map<String, Long> readableVersions(long space, long release) {
        var manifest = mapper.release(space, ReleaseChannel.EXPLORE.code(), release);
        if (manifest == null) return Map.of();
        return mapper.cards(number(manifest, "id"), space, ReleaseChannel.EXPLORE.code(), "").stream().collect(Collectors.toMap(
                card -> string(card, "id") + "@" + number(card, "version"), card -> number(card, "vid")));
    }

    /** 所有来源当前均可读取时，历史回答才可继续披露。 */
    public boolean canReadSources(long space, Set<Long> versions) {
        return mapper.exportEvidence(space, versions, Set.of()).stream().allMatch(row -> sourcePermitted(row.get("permitted")));
    }

    /** 来源权限驱动同时适配布尔及整数标记。 */
    public static boolean sourcePermitted(Object value) {
        return Boolean.TRUE.equals(value) || value instanceof Number number && number.intValue() == 1;
    }

    public record Ref(String workspace, String id, long version) {}
    public record Context(String workspace, String channel, long sequence, String selection, String taxonomyVersion) {}
    record Page<T>(List<T> items, String nextCursor) {}

    public final class View {
        final PolicyFence.Access space;
        final ReleaseChannel channel;
        final long manifest;
        final long taxonomy;
        final Context context;
        final String query;
        final HttpServletRequest request;
        final String user;
        final long epoch;
        private List<Map<String, Object>> cardList;
        private List<Map<String, Object>> edgeList;
        private Map<Long, Map<String, Object>> cardIndex;
        private Map<String, Map<String, Object>> exactCardIndex;
        private Map<Long, Map<String, List<String>>> facetIndex;
        private List<Map<String, Object>> termRows;
        private List<Map<String, Object>> aliasRows;
        private JsonNode catalog;
        private JsonNode design;
        private final Map<Long, List<Map<String, Object>>> claimViews = new HashMap<>();

        View(PolicyFence.Access space, ReleaseChannel channel, Map<String, Object> release,
             HttpServletRequest request, String user, long epoch, String query, boolean pinned) {
            this.space = space;
            this.channel = channel;
            this.manifest = release == null ? 0 : number(release, "id");
            this.taxonomy = release == null ? 0 : number(release, "taxonomyId");
            this.context = release == null ? null : new Context(space.key(), channel.code(), number(release, "sequence"),
                    pinned ? "PINNED" : "CURRENT", string(release, "taxonomyVersion"));
            this.request = request;
            this.user = user;
            this.epoch = epoch;
            this.query = query;
        }

        /** 助手按同一发行、专题范围和撤回状态组织证据。 */
        public PolicyFence.Access space() { return space; }
        public Context context() { return context; }
        public ReleaseChannel channel() { return channel; }
        public String query() { return query; }
        public long manifest() { return manifest; }
        public long epoch() { return epoch; }
        public String[] selectedTopics() { return request.getParameterValues("topic"); }

        /** 已确认版本的正文扩展和资源均以当前工作区为作用域。 */
        public String publishedPayload(long vid) { return published.payload(space.id(), vid); }
        public List<PublishedIllustration> publishedIllustrations(long vid) { return published.assets(space.id(), vid); }
        Map<String, Object> publishedOrigin(long vid) { return published.origin(space.id(), vid); }
        byte[] publishedImage(long vid, String asset) {
            var image = published.asset(space.id(), vid, asset);
            return image == null ? null : image.bytes();
        }

        /** 本轮证据选集使用本视图的权限快照和工作区。 */
        public List<Map<String, Object>> sourcePermissions(Set<Long> cards) {
            return mapper.exportEvidence(space.id(), cards, Set.of());
        }

        public List<Map<String, Object>> cards() {
            if (cardList == null) cardList = mapper.cards(manifest, space.id(), channel.code(), query);
            return cardList;
        }

        Map<Long, Map<String, Object>> index() {
            if (cardIndex == null) cardIndex = cards().stream().collect(Collectors.toMap(c -> number(c, "vid"), Function.identity()));
            return cardIndex;
        }

        /** 编排只需要当前发行中可读的端点，以版本行键定位。 */
        public Map<String, Object> versionRecord(long rowId) {
            return index().get(rowId);
        }

        public List<Map<String, Object>> edges() {
            if (edgeList == null) edgeList = mapper.edges(manifest, space.id(), channel.code());
            return edgeList;
        }

        Map<String, Object> card(String id, Long version) {
            return cards().stream().filter(c -> id.equals(c.get("id")) &&
                    (version == null || number(c, "version") == version)).findFirst().orElseThrow(ApiError::missing);
        }

        List<Map<String, Object>> history(String id) { return mapper.versions(space.id(), channel.code(), id); }

        public Ref ref(Map<String, Object> record) { return new Ref(space.key(), string(record, "id"), number(record, "version")); }

        Map<String, Object> summary(Map<String, Object> card) {
            var body = node(card.get("body"));
            return row("ref", ref(card), "type", card.get("type"), "title", card.get("title"), "summary", card.get("summary"),
                    "channel", channel.code(), "lifecycle", card.get("lifecycle"), "evidenceStatus", "UNASSESSED",
                    "classification", classification(card), "capabilityLevel", textField(body, "level"),
                    "readingBrief", textField(reading(card), "brief"));
        }

        public Map<String, Object> classification(Map<String, Object> card) {
            var facets = new LinkedHashMap<String, List<String>>(facets(card));
            String primary = textField(node(card.get("classification")), "domain");
            return row("primaryDomain", primary, "facets", facets);
        }

        public Map<String, List<String>> facets(Map<String, Object> card) {
            if (facetIndex == null) {
                facetIndex = new HashMap<>();
                for (var facet : mapper.facets(manifest)) {
                    facetIndex.computeIfAbsent(number(facet, "vid"), k -> new TreeMap<>())
                            .computeIfAbsent(string(facet, "dimension"), k -> new ArrayList<>()).add(string(facet, "code"));
                }
            }
            return facetIndex.getOrDefault(number(card, "vid"), Map.of());
        }

        List<Map<String, Object>> terms() {
            if (termRows == null) termRows = mapper.terms(taxonomy);
            return termRows;
        }

        List<Map<String, Object>> aliases() {
            if (aliasRows == null) aliasRows = mapper.aliases(taxonomy);
            return aliasRows;
        }

        public JsonNode catalog() {
            if (catalog == null) catalog = node(mapper.catalog(manifest, space.id()));
            return catalog;
        }

        /** 预览、菜单从同一发行读取。引用只能解析到可读的精确卡片。 */
        public JsonNode decode(Object value) { return node(value); }

        JsonNode design() {
            if (design == null) design = node(mapper.design(manifest, space.id()));
            return design;
        }

        /** 发行解读以可读卡片的精确版本为键，列表、搜索和正文从同一快照取得。 */
        public JsonNode reading(Map<String, Object> card) {
            return design().path("reading").path(card.get("id") + "@" + card.get("version"));
        }

        /** 计算条件跟随已解析的精确知识版本，历史快照没有定义时返回空节点。 */
        public JsonNode calculationDefinition(Map<String, Object> card) {
            return design().path("calculations").path(card.get("id") + "@" + card.get("version"));
        }

        /** 首批订单列表样例是静态契约资产，仍按精确引用进入同一读取入口。 */
        public JsonNode designSample(Map<String, Object> card) {
            String exact = card.get("id") + "@" + card.get("version");
            return "ux.order.list@1".equals(exact) ? legacyOrderDesign : design().path("structured").path(exact);
        }

        public Map<String, Object> byExactRef(String reference) {
            // 全部专题共用已授权的发行卡片索引，避免每个系统重复扫描整批知识。
            if (exactCardIndex == null) {
                exactCardIndex = cards().stream().collect(Collectors.toMap(
                        card -> card.get("id") + "@" + card.get("version"), card -> card));
            }
            return exactCardIndex.get(reference);
        }

        List<Map<String, Object>> claims(Map<String, Object> card) {
            long id = number(card, "vid");
            if (!claimViews.containsKey(id)) prepareClaims(Set.of(id));
            return claimViews.get(id);
        }

        /** 研究包只传入闭合且获授权的选集。批量读取保留逐张投影的声明和证据顺序。 */
        void prepareClaims(Set<Long> versions) {
            if (versions.isEmpty()) return;
            var evidenceByClaim = mapper.evidence(versions).stream().collect(Collectors.groupingBy(s -> number(s, "claimId")));
            var claimsByVersion = mapper.claims(versions).stream().collect(Collectors.groupingBy(c -> number(c, "versionId")));
            for (long version : versions) {
                var projected = claimsByVersion.getOrDefault(version, List.of()).stream()
                        .map(c -> row("key", c.get("key"), "text", c.get("text"), "kind", c.get("kind"),
                                "declaredLevel", c.get("declaredLevel"), "effectiveLevel", "UNASSESSED",
                                "evidence", evidenceByClaim.getOrDefault(number(c, "id"), List.of()).stream()
                                .map(e -> row("sourceKey", e.get("sourceKey"), "label", e.get("label"), "locator", e.get("locator"),
                                        "stance", e.get("stance"), "publicUrl", e.get("publicUrl"))).toList())).toList();
                claimViews.put(version, projected);
            }
        }

        public boolean matchesFilters(Map<String, Object> card) {
            for (String dimension : DIMENSIONS) {
                String[] requested = request.getParameterValues(dimension);
                if (requested == null) continue;
                if (requested.length > 20 || Arrays.stream(requested).anyMatch(s -> s.isEmpty() || s.length() > 191)) {
                    throw ApiError.invalid(KnowledgeErrorCode.FILTER_VALUE_OUT_OF_RANGE);
                }
                List<String> codes = switch (dimension) {
                    case "type" -> List.of(string(card, "type"));
                    case "evidence" -> List.of("UNASSESSED");
                    case "source" -> mapper.evidence(Set.of(number(card, "vid"))).stream().map(r -> string(r, "sourceKey")).toList();
                    default -> facets(card).getOrDefault(dimension, List.of());
                };
                if (Arrays.stream(requested).noneMatch(codes::contains)) return false;
            }
            return true;
        }

        /** 游标绑定账号、过滤条件、发行和授权序号，过期或变更需重新查询。 */
        <T> Page<T> page(List<T> items) {
            String limitParam = Objects.requireNonNullElse(request.getParameter("limit"), "20");
            if (!limitParam.matches("[1-9][0-9]?") || Integer.parseInt(limitParam) > 50) throw ApiError.invalid(KnowledgeErrorCode.PAGE_SIZE_OUT_OF_RANGE);
            int limit = Integer.parseInt(limitParam);
            var params = new TreeMap<String, List<String>>();
            request.getParameterMap().forEach((k, v) -> { if (!"cursor".equals(k)) params.put(k, Arrays.stream(v).sorted().toList()); });
            String binding = HexFormat.of().formatHex(sha256(json.writeValueAsString(
                    List.of(user, space.key(), channel.code(), manifest, epoch, request.getRequestURI(), params))));
            int start = parseCursor(request.getParameter("cursor"), binding);
            if (start > items.size()) throw ApiError.changed();
            int end = Math.min(items.size(), start + limit);
            return new Page<>(items.subList(start, end), end >= items.size() ? null : encodeCursor(end, binding));
        }
    }

    JsonNode node(Object value) {
        return value == null ? json.missingNode() : json.readTree(value.toString());
    }

    private String encodeCursor(int offset, String binding) {
        String payload = offset + ":" + Instant.now().plusSeconds(300).getEpochSecond() + ":" + binding;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                + "." + HexFormat.of().formatHex(sign(payload));
    }

    private int parseCursor(String cursor, String binding) {
        if (cursor == null) return 0;
        if (cursor.length() > 240) throw ApiError.invalid(KnowledgeErrorCode.INVALID_CURSOR);
        try {
            String[] parts = cursor.split("\\.", -1);
            if (parts.length != 2) throw new IllegalArgumentException();
            String payload = new String(Base64.getUrlDecoder().decode(parts[0]), java.nio.charset.StandardCharsets.UTF_8);
            if (!MessageDigest.isEqual(sign(payload), HexFormat.of().parseHex(parts[1]))) throw ApiError.changed();
            String[] token = payload.split(":");
            if (!binding.equals(token[2]) || Long.parseLong(token[1]) < Instant.now().getEpochSecond()) throw ApiError.changed();
            return Integer.parseInt(token[0]);
        } catch (IllegalArgumentException | IndexOutOfBoundsException invalid) {
            throw ApiError.invalid(KnowledgeErrorCode.INVALID_CURSOR);
        }
    }

    private byte[] sign(String payload) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(cursorKey, "HmacSHA256"));
            return mac.doFinal(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException error) { throw new IllegalStateException(error); }
    }
}
