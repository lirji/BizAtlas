package bizatlas.v2.assistant;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import bizatlas.contract.error.BusinessException;
import bizatlas.contract.error.ValidationException;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** V1 客户端使用的只读知识工具入口，全部消费 V2 Authority 的当前授权回执。 */
final class KnowledgeMcpTools {
    private static final int PAGE_SIZE = 20;
    private static final String CODE_PATTERN = "^[a-z][a-z0-9.-]{0,190}$";
    private static final long MAX_UNSIGNED = 0xffff_ffffL;
    private static final Map<String, Object> CODE = Map.of("type", "string", "pattern", CODE_PATTERN);
    private static final int MAX_QUERY_LENGTH = 200;
    private static final Map<String, Object> QUERY = Map.of("type", "string", "minLength", 1, "maxLength", MAX_QUERY_LENGTH);
    private static final Map<String, Object> RELEASE = Map.of("type", "integer", "minimum", 1, "maximum", MAX_UNSIGNED);
    private static final Map<String, Object> CURSOR = Map.of("type", "string", "minLength", 1, "maxLength", 240);
    private static final Map<String, Object> BOOLEAN = Map.of("type", "boolean");
    private static final String PROJECT_KEY_PATTERN = "^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$";
    private static final Map<String, Object> PROJECT_KEY = Map.of("type", "string", "pattern", PROJECT_KEY_PATTERN);
    private static final Map<String, Object> PROJECT_REVISION = Map.of("type", "integer", "minimum", 1, "maximum", Integer.MAX_VALUE);
    private static final int BRIEF_LENGTH = 1600;
    private static final int CONTEXT_DIMENSION_LENGTH = 100;
    private static final Map<String, Object> GOAL = Map.of("type", "string", "minLength", 1, "maxLength", BRIEF_LENGTH);
    private static final Map<String, Object> BACKGROUND = Map.of("type", "string", "maxLength", BRIEF_LENGTH);
    private static final Map<String, Object> DIMENSION = Map.of("type", "string", "maxLength", CONTEXT_DIMENSION_LENGTH);
    private static final String MENU = "MENU";
    private static final List<String> DESIGN_KINDS = List.of("UX_PATTERN", "FUNCTION", MENU);
    private static final Map<String, Object> DESIGN_KIND = Map.of("type", "string", "enum", DESIGN_KINDS);
    private static final Map<String, Object> SYSTEM = Map.of("topic", CODE, "module", CODE, "release", RELEASE);
    private static final Map<String, Object> EXACT = Map.of("card", CODE, "version", RELEASE, "release", RELEASE);
    private static final List<String> SYSTEM_REQUIRED = List.of("topic", "module", "release");
    private static final List<String> EXACT_REQUIRED = List.of("card", "version", "release");
    private static final List<String> SECTIONS = List.of("CAPABILITY", "SCENARIO", "FUNCTION", "UX_PATTERN",
            "RULE", "FLOW", "METRIC", "DOMAIN_MODEL", "ACCESS_PATTERN", "TECHNIQUE", "CHECK", "CASE", "MENU");
    private static final Map<String, Object> SECTION_SELECTION = Map.of("type", "array", "minItems", 1,
            "maxItems", SECTIONS.size(), "uniqueItems", true, "items", Map.of("type", "string", "enum", SECTIONS));
    private static final McpSchema.ToolAnnotations READ_ONLY = McpSchema.ToolAnnotations.builder()
            .readOnlyHint(true).destructiveHint(false).idempotentHint(true).openWorldHint(false).build();

    private final ObjectMapper json;
    private final McpAccess access;
    private final KnowledgeMcpAuthority authority;
    private final KnowledgeMcpCursor cursors = new KnowledgeMcpCursor();

    KnowledgeMcpTools(ObjectMapper json, McpAccess access) {
        this.json = json;
        this.access = access;
        authority = new KnowledgeMcpAuthority(json, access.bearer());
    }

    /** 注册已能按精确发行完整读取的工具，沿用原输入名称和分页语义。 */
    List<SyncToolSpecification> specifications() {
        return List.of(
                tool("search_knowledge", "用关键词或业务描述搜索可读探索知识，返回精确引用及分页。",
                        Map.of("query", QUERY, "topic", CODE, "release", RELEASE, "cursor", CURSOR), List.of("query"), this::search),
                tool("list_domains", "读取发行的业务领域和候选状态。", Map.of("release", RELEASE),
                        List.of(), this::domains),
                tool("get_business_system", "按专题和系统键查知识、菜单及依赖。", SYSTEM, SYSTEM_REQUIRED, this::system),
                tool("get_capability_map", "读取发行的能力树和系统键，专题省略时读全景。",
                        Map.of("topic", CODE, "release", RELEASE, "cursor", CURSOR), List.of(), this::map),
                tool("get_knowledge", "按指定发行和版次读取正文、预览及证据。", EXACT, EXACT_REQUIRED, this::knowledge),
                tool("get_related_knowledge", "读取精确版本在同一发行中的一跳可读关系。",
                        with(EXACT, "cursor", CURSOR), EXACT_REQUIRED, this::relations),
                tool("analyze_knowledge_gaps", "读取系统缺口及缺少直接引用的知识类型。", SYSTEM,
                        SYSTEM_REQUIRED, this::gaps),
                tool("get_design_artifacts", "按系统查询指定探索发行的页面、功能或菜单。返回精确知识引用。",
                        Map.of("module", CODE, "kind", DESIGN_KIND, "release", RELEASE, "query", QUERY, "cursor", CODE),
                        List.of("module", "kind", "release"), this::designArtifacts),
                tool("get_project_revision", "读取参考工作空间中本人项目的精确修订。",
                        Map.of("project", PROJECT_KEY, "revision", PROJECT_REVISION, "release", RELEASE),
                        List.of("project", "revision", "release"), this::projectRevision),
                tool("recommend_business_systems", "用参考发行和业务简报生成确定性系统建议与条件依赖，不创建项目。",
                        Map.of("release", RELEASE, "goal", GOAL, "background", BACKGROUND, "industry", DIMENSION,
                                "mode", DIMENSION, "terminal", DIMENSION, "role", DIMENSION),
                        List.of("release", "goal"), this::recommendations),
                readOnlyTool("get_project_design_evidence", "按实际工作空间读取本人项目修订及已获授权的设计参考。",
                        Map.of("workspace", CODE, "project", PROJECT_KEY, "revision", PROJECT_REVISION, "release", RELEASE),
                        List.of("workspace", "project", "revision", "release"), this::projectEvidence),
                tool("export_knowledge_package", "获取授权研究知识包、预览与精确引用。",
                        with(with(with(SYSTEM, "sections", SECTION_SELECTION), "preview", BOOLEAN),
                                "grantsOperatingQualification", BOOLEAN),
                        List.of("topic", "module", "release", "sections"), this::pack));
    }

    private SyncToolSpecification tool(String name, String description, Map<String, Object> properties,
                                       List<String> required, Reading reading) {
        return readOnlyTool(name, description, properties, required, args -> {
            var call = authority.pin(args.has("release") ? args.path("release").longValue() : null);
            var result = reading.read(call, args);
            call.confirm();
            return result;
        });
    }

    private SyncToolSpecification readOnlyTool(String name, String description, Map<String, Object> properties,
                                               List<String> required, AuthorizedReading reading) {
        var schema = Map.of("type", "object", "properties", properties, "required", required, "additionalProperties", false);
        var tool = McpSchema.Tool.builder(name, schema).description(description).annotations(READ_ONLY).build();
        return new SyncToolSpecification(tool, (exchange, request) -> {
            boolean accepted = false;
            try {
                var arguments = json.valueToTree(request.arguments() == null ? Map.of() : request.arguments());
                validate(arguments, properties, required);
                var result = reading.read(arguments);
                var reply = McpSchema.CallToolResult.builder().addTextContent(json.writeValueAsString(result)).isError(false).build();
                accepted = true;
                return reply;
            } catch (BusinessException failure) {
                return error(failure.error(), failure.getMessage());
            } catch (ValidationException invalid) {
                return error(invalid.error(), invalid.getMessage());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return unavailable();
            } catch (IOException | JacksonException | IllegalArgumentException failure) {
                return unavailable();
            } finally {
                access.audit(name, accepted);
            }
        });
    }

    private McpSchema.CallToolResult unavailable() {
        var error = AssistantErrorCode.UPSTREAM_RECEIPT_INCOMPLETE;
        return error(error, error.message());
    }

    private McpSchema.CallToolResult error(bizatlas.contract.error.ErrorCode error, String message) {
        var body = Map.of("code", error.code(), "message", message);
        return McpSchema.CallToolResult.builder().addTextContent(json.writeValueAsString(body)).isError(true).build();
    }

    private JsonNode domains(KnowledgeMcpAuthority.Call call, JsonNode args) throws IOException, InterruptedException {
        return object().set("items", call.releaseGet("/mcp/domains")).putNull("nextCursor").set("release", call.release());
    }

    private JsonNode search(KnowledgeMcpAuthority.Call call, JsonNode args) throws IOException, InterruptedException {
        var receipt = call.search(args.path("query").stringValue(), args.path("topic").asString(null),
                args.path("cursor").asString(null));
        if (receipt.path("sequence").asLong(0) != call.sequence() || receipt.path("policyEpoch").asLong(-1) != call.epoch()
                || !receipt.path("items").isArray() || receipt.path("items").size() > PAGE_SIZE) {
            throw new BusinessException(AssistantErrorCode.CATALOG_REFERENCE_MISMATCH);
        }
        var result = object();
        copy(receipt, result, "items", "total", "nextCursor");
        result.set("release", call.release());
        return result;
    }

    private JsonNode knowledge(KnowledgeMcpAuthority.Call call, JsonNode args) throws IOException, InterruptedException {
        String card = args.path("card").stringValue();
        long version = args.path("version").longValue();
        var upstream = call.releaseGet("/read/" + card + "/" + version + "?purpose=" + KnowledgeMcpAuthority.PURPOSE);
        var exact = upstream.path("reference");
        if (exact.path("sequence").asLong(0) != call.sequence() || !card.equals(exact.path("knowledgeId").asString())
                || exact.path("version").asLong(0) != version) {
            throw new BusinessException(AssistantErrorCode.CATALOG_REFERENCE_MISMATCH);
        }
        var result = requireObject(upstream).deepCopy();
        JsonNode related = edges(call, card + "/" + version);
        result.set("relations", related);
        var references = json.createArrayNode();
        related.valueStream().map(edge -> card.equals(edge.path("source").path("id").asString())
                        && version == edge.path("source").path("version").asLong()
                        ? edge.path("target") : edge.path("source"))
                .distinct().forEach(references::add);
        result.set("references", references);
        var summary = object();
        summary.set("ref", reference(card, version));
        copy(upstream, summary, "title", "type", "summary", "lifecycle");
        var sections = json.createArrayNode();
        upstream.path("sections").propertyStream().forEach(field -> {
            var section = object().put("key", field.getKey()).put("format", "TEXT");
            section.set("text", field.getValue());
            sections.add(section);
        });
        result.set("summary", summary);
        result.set("sections", sections);
        result.set("release", call.release());
        result.put("representation", "RESOLVED");
        result.put("viewStatus", upstream.path("partial").asBoolean() ? "INCOMPLETE" : "COMPLETE");
        return result;
    }

    private JsonNode relations(KnowledgeMcpAuthority.Call call, JsonNode args) throws IOException, InterruptedException {
        String exact = args.path("card").stringValue() + "/" + args.path("version").longValue();
        String selection = "relations:" + exact;
        int offset = cursors.decode(args.path("cursor").asString(null), selection, call);
        var rows = edges(call, exact).valueStream().toList();
        var result = page("items", rows, offset, selection, call);
        return result.set("release", call.release());
    }

    private JsonNode edges(KnowledgeMcpAuthority.Call call, String exact) throws IOException, InterruptedException {
        var edges = call.releaseGet("/mcp/relations/" + exact);
        if (!edges.isArray()) throw new BusinessException(AssistantErrorCode.UPSTREAM_RECEIPT_INCOMPLETE);
        return edges;
    }

    private JsonNode map(KnowledgeMcpAuthority.Call call, JsonNode args) throws IOException, InterruptedException {
        String topic = args.path("topic").asString("atlas");
        String selection = "map:" + topic;
        int offset = cursors.decode(args.path("cursor").asString(null), selection, call);
        List<JsonNode> nodes = new ArrayList<>();
        JsonNode groups;
        JsonNode flows = json.createArrayNode();
        if ("atlas".equals(topic)) {
            var atlas = call.releaseGet("/mcp/atlas");
            atlas.path("topics").forEach(each -> {
                var root = node(each.path("key").asString(), null, each.path("title").asString(), "GROUP",
                        each.path("key").asString(), each.path("status").asString(), true);
                copy(each, root, "definition", "gap");
                nodes.add(root);
            });
            groups = atlas.path("moduleGroups");
        } else {
            var selected = topic(call, topic);
            for (var domain : selected.path("domains")) {
                String key = domain.path("key").asString();
                var root = node(topic + "." + key, null, domain.path("title").asString(), "GROUP", topic,
                        state(domain.path("nodes").valueStream().anyMatch(KnowledgeMcpTools::hasCard)), !domain.path("nodes").isEmpty());
                root.put("domain", key).put("level", "L0");
                copy(domain, root, "definition");
                nodes.add(root);
            }
            for (var domain : selected.path("domains")) {
                String key = domain.path("key").asString();
                domain.path("nodes").forEach(child -> append(nodes, child, topic, key, topic + "." + key));
            }
            groups = groups(selected.path("groups"));
            flows = summaries(selected.path("flows"));
        }
        var result = page("nodes", nodes, offset, selection, call).put("view", topic).put("version", call.sequence());
        result.set("release", call.release());
        result.set("moduleGroups", groups);
        result.set("flows", flows);
        return result;
    }

    private JsonNode system(KnowledgeMcpAuthority.Call call, JsonNode args) throws IOException, InterruptedException {
        var module = module(call, args);
        return object().set("release", call.release()).set("module", module);
    }

    private JsonNode gaps(KnowledgeMcpAuthority.Call call, JsonNode args) throws IOException, InterruptedException {
        var module = module(call, args);
        var result = object().put("key", module.path("key").asString()).put("menusAvailable", !module.path("menus").isEmpty());
        result.set("release", call.release());
        result.set("gaps", module.path("gaps"));
        var exceptions = module.path("inapplicable");
        if (exceptions.isObject()) result.set("inapplicable", exceptions);
        result.set("missingDirectTypes", json.valueToTree(SECTIONS.stream()
                .filter(type -> !"MENU".equals(type) && !module.path("counts").has(type)).toList()));
        return result;
    }

    /** 复用权威产品设计目录，菜单与页面列表都有同一研究用途和精确发行。 */
    private JsonNode designArtifacts(KnowledgeMcpAuthority.Call call, JsonNode args) throws IOException, InterruptedException {
        String kind = args.path("kind").stringValue();
        String module = args.path("module").stringValue();
        if (MENU.equals(kind) && (args.has("query") || args.has("cursor"))) {
            throw new ValidationException(AssistantErrorCode.MCP_ARGUMENTS_INVALID);
        }
        var path = new StringBuilder("/design?purpose=").append(KnowledgeMcpAuthority.PURPOSE)
                .append("&release=").append(call.sequence()).append("&kind=").append(kind).append("&module=").append(module);
        if (args.has("query")) path.append("&q=").append(URLEncoder.encode(args.path("query").stringValue(),
                StandardCharsets.UTF_8));
        if (args.has("cursor")) path.append("&cursor=").append(args.path("cursor").stringValue());
        var catalog = call.get(path.toString());
        if (catalog.path("sequence").asLong() != call.sequence()
                || !KnowledgeMcpAuthority.PURPOSE.equals(catalog.path("purpose").asString())) {
            throw new BusinessException(AssistantErrorCode.CATALOG_REFERENCE_MISMATCH);
        }
        ObjectNode result = object().put("module", module).put("kind", kind).set("release", call.release());
        if (MENU.equals(kind)) {
            if (!catalog.path("menus").isArray() || !catalog.path("selected").isNull()
                    && !module.equals(catalog.path("selected").path("key").asString())) {
                throw new BusinessException(AssistantErrorCode.CATALOG_REFERENCE_MISMATCH);
            }
            copy(catalog, result, "selected", "menus");
        } else {
            if (!catalog.path("items").isArray()) throw new BusinessException(AssistantErrorCode.UPSTREAM_RECEIPT_INCOMPLETE);
            var items = json.createArrayNode();
            for (var card : catalog.path("items")) {
                if (!card.path("id").asString("").matches(CODE_PATTERN) || !valid(card.path("version"), RELEASE)) {
                    throw new BusinessException(AssistantErrorCode.CATALOG_REFERENCE_MISMATCH);
                }
                var projected = object();
                copy(card, projected, "title", "summary");
                projected.set("ref", reference(card.path("id").asString(), card.path("version").asLong()));
                items.add(projected);
            }
            result.set("items", items);
            copy(catalog, result, "total", "nextCursor");
        }
        return result;
    }

    /** 拒绝规划服务返回异发行、异项目或异修订回执，防止跨项目或跨版本组合材料。 */
    private JsonNode projectRevision(KnowledgeMcpAuthority.Call call, JsonNode args) throws IOException, InterruptedException {
        String key = args.path("project").stringValue();
        long revision = args.path("revision").longValue();
        var result = call.project(key, revision);
        if (result.path("release").asLong() != call.sequence() || !key.equals(result.path("key").asString())
                || result.path("revision").asLong() != revision || !result.path("context").isObject()) {
            throw new BusinessException(AssistantErrorCode.CATALOG_REFERENCE_MISMATCH);
        }
        return object().set("release", call.release()).set("project", result);
    }

    /** 规划服务按显式参考空间与发行重查推荐证据，简报只在本机规划服务计算。 */
    private JsonNode recommendations(KnowledgeMcpAuthority.Call call, JsonNode args) throws IOException, InterruptedException {
        var context = new HashMap<String, Object>();
        for (var field : List.of("goal", "background", "industry", "mode", "terminal", "role")) {
            context.put(field, args.path(field).asString(""));
        }
        context.put("systems", List.of());
        var advice = call.recommendations(context);
        if (advice.path("release").asLong() != call.sequence() || !advice.path("candidates").isArray()
                || !advice.path("dependencies").isArray() || !advice.path("excluded").isArray()) {
            throw new BusinessException(AssistantErrorCode.CATALOG_REFERENCE_MISMATCH);
        }
        return object().set("release", call.release()).set("advice", advice);
    }

    /** 项目证据来自项目自身空间，不能借用同号参考发行或其他空间的精确引用。 */
    private JsonNode projectEvidence(JsonNode args) throws IOException, InterruptedException {
        String workspace = args.path("workspace").stringValue();
        String key = args.path("project").stringValue();
        long revision = args.path("revision").longValue();
        long release = args.path("release").longValue();
        var result = authority.projectEvidence(key, revision, workspace);
        if (result.path("release").asLong() != release || !workspace.equals(result.path("workspace").asString())
                || !key.equals(result.path("key").asString()) || result.path("revision").asLong() != revision
                || !result.path("context").isObject() || !result.path("systems").isArray()) {
            throw new BusinessException(AssistantErrorCode.CATALOG_REFERENCE_MISMATCH);
        }
        return result;
    }

    private JsonNode pack(KnowledgeMcpAuthority.Call call, JsonNode args) throws IOException, InterruptedException {
        var body = new HashMap<String, Object>();
        body.put("format", args.path("preview").asBoolean(true) ? "PREVIEW" : "JSON");
        body.put("sections", args.path("sections").valueStream().map(JsonNode::stringValue).toList());
        if (args.has("grantsOperatingQualification")) {
            body.put("grantsOperatingQualification", args.path("grantsOperatingQualification").booleanValue());
        }
        return call.releasePost("/maps/" + args.path("topic").stringValue() + "/system-pack?module="
                + args.path("module").stringValue() + "&purpose=" + KnowledgeMcpAuthority.PURPOSE, body);
    }

    private ObjectNode module(KnowledgeMcpAuthority.Call call, JsonNode args) throws IOException, InterruptedException {
        String topic = args.path("topic").stringValue();
        String key = args.path("module").stringValue();
        var module = topic(call, topic).path("groups").valueStream()
                .flatMap(group -> group.path("modules").valueStream())
                .filter(each -> key.equals(each.path("key").asString())).findFirst()
                .orElseThrow(() -> new BusinessException(AssistantErrorCode.CATALOG_HTTP_ERROR,
                        AssistantErrorCode.CATALOG_HTTP_ERROR.message().formatted(404), null));
        var result = moduleSummary(module);
        copy(module, result, "definition", "objects", "lifecycle", "gaps");
        result.set("knowledge", summaries(module.path("cards")));
        var notes = call.releaseGet("/mcp/maps/" + topic + "/modules/" + key);
        if (notes.path("sequence").asLong(0) != call.sequence() || !key.equals(notes.path("key").asString())) {
            throw new BusinessException(AssistantErrorCode.CATALOG_REFERENCE_MISMATCH);
        }
        if (!notes.path("guides").isEmpty()) result.set("guides", notes.path("guides"));
        if (!notes.path("inapplicable").isEmpty()) result.set("inapplicable", notes.path("inapplicable"));
        var menus = call.get("/design?kind=MENU&release=" + call.sequence() + "&purpose=" + KnowledgeMcpAuthority.PURPOSE
                + "&module=" + key);
        result.set("menus", menus.path("menus"));
        var dependencies = json.createArrayNode();
        for (var dependency : call.releaseGet("/maps/" + topic + "/modules/" + key + "/dependencies")) {
            var projection = object();
            copy(dependency, projection, "reason", "strength", "conditions", "sourceTitle", "targetTitle");
            projection.set("ref", exactRef(dependency.path("reference")));
            projection.set("source", exactRef(dependency.path("source")));
            projection.set("target", exactRef(dependency.path("target")));
            dependencies.add(projection);
        }
        result.set("dependencies", dependencies);
        return result;
    }

    private JsonNode topic(KnowledgeMcpAuthority.Call call, String topic) throws IOException, InterruptedException {
        var map = call.get("/maps/" + topic + "?release=" + call.sequence());
        var selected = map.path("selected");
        if (!selected.isObject() || map.path("sequence").asLong(0) != call.sequence()
                || !topic.equals(selected.path("topic").path("key").asString())) {
            throw new BusinessException(AssistantErrorCode.CATALOG_REFERENCE_MISMATCH);
        }
        return selected;
    }

    private ArrayNode groups(JsonNode groups) {
        var result = json.createArrayNode();
        groups.forEach(group -> {
            var projected = object();
            copy(group, projected, "title");
            var modules = json.createArrayNode();
            group.path("modules").forEach(module -> modules.add(moduleSummary(module)));
            projected.set("modules", modules);
            result.add(projected);
        });
        return result;
    }

    private ObjectNode moduleSummary(JsonNode module) {
        var result = object();
        copy(module, result, "key", "title", "domain", "description", "depth", "availability");
        var counts = new java.util.TreeMap<String, Integer>();
        module.path("cards").forEach(card -> counts.merge(card.path("type").asString(), 1, Integer::sum));
        result.set("counts", json.valueToTree(counts));
        int count = module.path("cards").size();
        return result.put("status", state(count > 0)).put("count", count);
    }

    private ArrayNode summaries(JsonNode cards) {
        var result = json.createArrayNode();
        cards.forEach(card -> {
            var summary = object();
            copy(card, summary, "title", "type", "summary");
            summary.set("ref", reference(card.path("id").asString(), card.path("version").asLong()));
            result.add(summary);
        });
        return result;
    }

    private static boolean hasCard(JsonNode node) {
        return node.path("card").isObject() || node.path("children").valueStream().anyMatch(KnowledgeMcpTools::hasCard);
    }

    private void append(List<JsonNode> nodes, JsonNode current, String topic, String domain, String parent) {
        String key = current.path("stableKey").asString();
        var card = current.path("card");
        boolean available = card.isObject();
        var children = current.path("children");
        var node = node(key, parent, current.path("title").asString(), available ? "KNOWLEDGE" : "PLANNED",
                topic, state(available), !children.isEmpty());
        node.put("domain", domain);
        copy(current, node, "level", "definition");
        if (available) node.set("ref", reference(card.path("id").asString(), card.path("version").asLong()));
        nodes.add(node);
        children.forEach(child -> append(nodes, child, topic, domain, key));
    }

    private ObjectNode node(String key, String parent, String label, String kind, String topic, String state, boolean children) {
        return object().put("key", key).put("parentKey", parent).put("label", label).put("nodeKind", kind)
                .put("topic", topic).put("status", state).put("hasChildren", children);
    }

    private ObjectNode page(String key, List<JsonNode> rows, int offset, String selection, KnowledgeMcpAuthority.Call call) {
        if (offset > 0 && offset >= rows.size()) throw new ValidationException(AssistantErrorCode.MCP_CURSOR_INVALID);
        int end = Math.min(rows.size(), offset + PAGE_SIZE);
        var entries = json.createArrayNode();
        rows.subList(offset, end).forEach(entries::add);
        var result = object().put("nextCursor", end < rows.size() ? cursors.encode(end, selection, call) : null)
                .put("truncated", end < rows.size());
        return result.set(key, entries);
    }

    private ObjectNode exactRef(JsonNode exact) {
        return reference(exact.path("knowledgeId").asString(), exact.path("version").asLong());
    }

    private ObjectNode reference(String id, long version) {
        return object().put("workspace", "reference").put("id", id).put("version", version);
    }

    private ObjectNode object() {
        return json.createObjectNode();
    }

    private static ObjectNode requireObject(JsonNode node) {
        if (node instanceof ObjectNode object) return object;
        throw new BusinessException(AssistantErrorCode.UPSTREAM_RECEIPT_INCOMPLETE);
    }

    private static String state(boolean available) {
        return available ? "CANDIDATE" : "PLANNED";
    }

    private static void copy(JsonNode from, ObjectNode to, String... fields) {
        for (String field : fields) {
            if (from.has(field)) to.set(field, from.get(field));
        }
    }

    private static Map<String, Object> with(Map<String, Object> base, String key, Object value) {
        var result = new HashMap<>(base);
        result.put(key, value);
        return Map.copyOf(result);
    }

    private static void validate(JsonNode args, Map<String, Object> fields, List<String> required) {
        if (!args.isObject() || !required.stream().allMatch(args::has)
                || !args.propertyStream().allMatch(field -> valid(field.getValue(), fields.get(field.getKey())))) {
            throw new ValidationException(AssistantErrorCode.MCP_ARGUMENTS_INVALID);
        }
    }

    private static boolean valid(JsonNode node, Object schema) {
        if (schema == CODE) return node.isTextual() && node.stringValue().matches(CODE_PATTERN);
        if (schema == QUERY) return node.isTextual() && !node.stringValue().isBlank()
                && node.stringValue().codePointCount(0, node.stringValue().length()) <= MAX_QUERY_LENGTH;
        if (schema == RELEASE) return node.isIntegralNumber() && node.canConvertToLong()
                && node.longValue() > 0 && node.longValue() <= MAX_UNSIGNED;
        if (schema == CURSOR) return node.isTextual() && !node.stringValue().isEmpty() && node.stringValue().length() <= 240;
        if (schema == BOOLEAN) return node.isBoolean();
        if (schema == PROJECT_KEY) return node.isTextual() && node.stringValue().matches(PROJECT_KEY_PATTERN);
        if (schema == PROJECT_REVISION) return node.isIntegralNumber() && node.canConvertToInt() && node.intValue() > 0;
        if (schema == DESIGN_KIND) return node.isTextual() && DESIGN_KINDS.contains(node.stringValue());
        if (schema == GOAL) return boundedText(node, BRIEF_LENGTH) && !node.stringValue().isBlank();
        if (schema == BACKGROUND) return boundedText(node, BRIEF_LENGTH);
        if (schema == DIMENSION) return boundedText(node, CONTEXT_DIMENSION_LENGTH);

        return schema == SECTION_SELECTION && node.isArray() && !node.isEmpty() && node.size() <= SECTIONS.size()
                && hasValidSections(node);
    }

    private static boolean boundedText(JsonNode value, int maximum) {
        return value.isTextual() && value.stringValue().length() <= maximum;
    }

    @FunctionalInterface
    private interface AuthorizedReading {
        JsonNode read(JsonNode args) throws IOException, InterruptedException;
    }

    private static boolean hasValidSections(JsonNode node) {
        var used = new HashSet<String>();
        return node.valueStream().allMatch(item -> item.isTextual() && SECTIONS.contains(item.stringValue())
                && used.add(item.stringValue()));
    }

    @FunctionalInterface
    private interface Reading {
        JsonNode read(KnowledgeMcpAuthority.Call call, JsonNode args) throws IOException, InterruptedException;
    }
}
