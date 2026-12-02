package bizatlas;

import bizatlas.identity.PolicyFence;

import bizatlas.common.ApiError;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** 在独立 MySQL 中验证真实会话、双事务撤回和发行历史读取。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "bizatlas.ai.provider=OFF")
@EnabledIfEnvironmentVariable(named = "BIZATLAS_TEST_MYSQL", matches = "true")
class AtlasMysqlTest {
    @LocalServerPort int port;
    @Autowired PolicyFence policy;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Value("${bizatlas.seed.password}") String ownerPassword;
    @Value("${bizatlas.seed.reader-password}") String readerPassword;

    @Test void readsActualKnowledgeAndEnforcesCurrentWithdrawal() throws Exception {
        var owner = client();
        var reader = client();
        assertEquals(401, http(reader, "GET", "/home", null, Map.of()).statusCode());
        assertEquals(403, http(owner, "POST", "/session", "{}", Map.of("Content-Type", "application/json")).statusCode());
        login(owner, "owner", ownerPassword);
        login(reader, "reader", readerPassword);
        String path = "/knowledge/ux.shop.list/versions/2";
        var old = get(reader, path + "?release=1");
        assertEquals("EXPLORE", old.path("release").path("channel").asText());
        assertEquals("DRAFT", old.path("summary").path("lifecycle").asText());
        assertTrue(inheritsLayout(old));
        assertFalse(inheritsLayout(get(reader, path + "?release=1&representation=RAW")));
        assertEquals(0, get(reader, "/search?purpose=FORMAL_REVIEW").path("total").asInt());
        var order = get(reader, "/knowledge/ux.order.list");
        assertEquals(5, order.path("designExample").path("fields").size());
        assertEquals("ux.order.list", get(reader, "/search?q=B%E7%AB%AF%E8%AE%A2%E5%8D%95%E9%A1%B5%E9%9D%A2")
                .path("items").get(0).path("ref").path("id").asText());
        assertEquals(62, db.queryForObject("""
                SELECT COUNT(*) FROM release_card c JOIN release_manifest m ON m.id=c.manifest_id WHERE m.sequence_no=1
                """, Integer.class));
        assertTrue(get(reader, "/home").path("topics").valueStream().allMatch(t -> t.path("count").asInt() > 0));
        int latest = db.queryForObject("SELECT MAX(sequence_no) FROM release_manifest", Integer.class);
        var home = get(reader, "/home");
        assertEquals(latest, home.path("release").path("sequence").asInt());
        verifySystemPackAuthorization(owner, reader, latest);
        if (latest >= 12) verifyGuideWithdrawal(reader);
        if (latest >= 23) verifyIllustrationWithdrawal(reader);
        var center = get(reader, "/maps/ecommerce?module=module.ecommerce.order&release=2").path("module");
        assertEquals(13L, center.path("knowledge").valueStream().filter(c ->
                "SCENARIO".equals(c.path("type").asText()) && c.path("ref").path("id").asText().startsWith("scn.order.")).count());
        assertTrue(center.path("menus").size() > 0);
        var active = get(reader, "/maps/ecommerce?module=module.ecommerce.order").path("module");
        assertTrue(active.path("counts").path("CHECK").asInt() >= 3);
        var systemGroups = get(reader, "/maps/atlas").path("moduleGroups");
        assertEquals(home.path("topics").size(), systemGroups.size());
        if (latest >= 24) {
            assertTrue(systemGroups.valueStream().anyMatch(group -> "CRM 客户管理".equals(group.path("title").asText())));
            assertEquals(9, get(reader, "/maps/atlas?release=24").path("moduleGroups").size());
            assertEquals(8, get(reader, "/maps/atlas?release=23").path("moduleGroups").size());
        }
        assertEquals(404, http(reader, "GET", "/knowledge/flow.commerce.reverse-after-sale/versions/1?release=3",
                null, Map.of()).statusCode());
        assertEquals(68, db.queryForObject("""
                SELECT COUNT(*) FROM release_relation r JOIN release_manifest m ON m.id=r.manifest_id WHERE m.sequence_no=1
                """, Integer.class));
        assertTrue(db.queryForObject("SELECT COUNT(*) FROM collection_version WHERE kind='PACKAGE'", Integer.class) > 6);
        assertEquals(2, db.queryForObject("SELECT @@ngram_token_size", Integer.class));
        assertEquals(1, db.queryForObject("SELECT @@session.innodb_ft_enable_stopword", Integer.class));
        assertEquals("utf8mb4", db.queryForObject("SELECT @@character_set_connection", String.class));
        assertTrue(db.queryForObject("""
                SELECT COUNT(*) FROM search_document
                WHERE MATCH(title,search_text) AGAINST('订单异常' IN BOOLEAN MODE)
                """, Integer.class) > 0);
        assertEquals("+00:00", db.queryForObject("SELECT @@session.time_zone", String.class));
        assertEquals(7, db.queryForObject("""
                SELECT COUNT(*) FROM flyway_schema_history WHERE success AND
                  version IN ('001','001.1','001.2','001.3','001.4','001.5','002')
                """, Integer.class));
        verifyDraftWorkspace(owner, reader);
        verifyProjects(owner, reader, latest);
        verifyAssistantReadFence(reader);
        assertThrows(ApiError.Problem.class, () -> policy.revokeReader("reader", PolicyFence.REFERENCE_WORKSPACE, "owner"));

        // 构拟的后续发行保留同一卡片，省略通用列表关系，检验固定历史上下文。
        policy.change(() -> {
            db.update("""
                    INSERT INTO release_manifest(workspace_id,channel,sequence_no,taxonomy_id,author_id)
                    SELECT workspace_id,channel,?,taxonomy_id,author_id FROM release_manifest WHERE sequence_no=?
                    """, latest + 1, latest);
            long first = db.queryForObject("SELECT id FROM release_manifest WHERE sequence_no=?", Long.class, latest);
            long second = db.queryForObject("SELECT id FROM release_manifest WHERE sequence_no=?", Long.class, latest + 1);
            db.update("INSERT INTO release_card SELECT ?,item_id,version_id FROM release_card WHERE manifest_id=?", second, first);
            db.update("""
                    INSERT INTO release_relation
                    SELECT ?,rr.relation_id,rr.assertion_sha FROM release_relation rr
                    JOIN relation_version v ON v.id=rr.relation_id
                    JOIN knowledge_item k ON k.id=(SELECT item_id FROM knowledge_version WHERE id=v.source_vid)
                    WHERE rr.manifest_id=? AND (k.stable_id<>'ux.shop.list' OR v.type_code<>'VARIANT_OF')
                    """, second, first);
            db.update("INSERT INTO release_collection SELECT ?,collection_id FROM release_collection WHERE manifest_id=?", second, first);
            db.update("UPDATE release_head SET manifest_id=? WHERE manifest_id=?", second, first);
            return second;
        });
        var current = get(reader, path);
        assertEquals(latest + 1, current.path("release").path("sequence").asInt());
        assertFalse(inheritsLayout(current));
        assertTrue(inheritsLayout(get(reader, path + "?release=1")));

        policy.change(() -> db.update("""
                UPDATE knowledge_version v JOIN knowledge_item k ON k.id=v.item_id
                SET v.state='WITHDRAWN' WHERE k.stable_id='ux.generic.list'
                """));
        var partial = get(reader, path + "?release=1");
        assertEquals("INCOMPLETE", partial.path("viewStatus").asText());
        assertFalse(partial.toString().contains("ux.generic.list"));
        assertEquals(404, http(reader, "GET", "/knowledge/ux.generic.list/versions/2?release=1", null, Map.of()).statusCode());
        assertEquals("WITHDRAWN", get(reader, "/knowledge/ux.generic.list/versions").path("items").get(0).path("state").asText());

        var ready = new CountDownLatch(1);
        var committed = new CountDownLatch(1);
        var reads = new AtomicInteger();
        try (var worker = Executors.newSingleThreadExecutor()) {
            var projected = worker.submit(() -> policy.protect(epoch -> {
                policy.require("reader", PolicyFence.REFERENCE_WORKSPACE);
                if (reads.incrementAndGet() == 1) {
                    ready.countDown();
                    await(committed);
                    // 普通 RR 快照读仍旧，Mapper 的最终 FOR SHARE 必须发现更改。
                    assertEquals(epoch, policy.epoch());
                }
                return "private";
            }));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            try {
                policy.revokeReader("owner", PolicyFence.REFERENCE_WORKSPACE, "reader");
            } finally {
                committed.countDown();
            }
            var blocked = assertThrows(ExecutionException.class, () -> projected.get(5, TimeUnit.SECONDS));
            assertInstanceOf(ApiError.Problem.class, blocked.getCause());
            assertEquals("FORBIDDEN", ((ApiError.Problem) blocked.getCause()).code());
        }
        assertEquals(403, http(reader, "GET", path + "?release=1", null, Map.of()).statusCode());
        assertEquals(200, http(owner, "GET", path + "?release=1", null, Map.of()).statusCode());
    }

    private boolean inheritsLayout(JsonNode detail) {
        for (var s : detail.path("sections")) {
            if ("layout".equals(s.path("key").asText()) &&
                    "INHERITED".equals(s.path("provenance").path("kind").asText())) return true;
        }
        return false;
    }

    private void await(CountDownLatch latch) {
        try { assertTrue(latch.await(5, TimeUnit.SECONDS)); }
        catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new AssertionError(error); }
    }

    private HttpClient client() { return HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build(); }

    private void verifyDraftWorkspace(HttpClient owner, HttpClient reader) throws Exception {
        String path = "/manage/drafts/" + java.util.UUID.randomUUID();
        String request = """
                {"revision":0,"content":{"title":"工作草稿事务验收","type":"METRIC","topic":"marketing","domain":"domain.marketing",
                "summary":"","scope":"","fields":{"calculation":"固定观察窗口及有效分母"}}}
                """;
        assertEquals(403, http(reader, "PUT", path, request, csrfHeaders(reader)).statusCode());
        assertEquals(404, http(owner, "GET", path, null, Map.of()).statusCode());
        var first = http(owner, "PUT", path, request, csrfHeaders(owner));
        assertEquals(200, first.statusCode(), first.body());
        assertEquals(1, get(owner, path).path("revision").asLong());
        assertEquals(200, http(owner, "PUT", path, request, csrfHeaders(owner)).statusCode());
        assertEquals(1, get(owner, path).path("revision").asLong());
        assertEquals(409, http(owner, "PUT", path, request.replace("固定观察窗口", "过期编辑"), csrfHeaders(owner)).statusCode());
        var results = get(owner, "/search?q=%E5%B7%A5%E4%BD%9C%E8%8D%89%E7%A8%BF%E4%BA%8B%E5%8A%A1%E9%AA%8C%E6%94%B6").path("items");
        assertTrue(results.valueStream().noneMatch(item -> "工作草稿事务验收".equals(item.path("title").asText())));
    }

    private void verifyAssistantReadFence(HttpClient reader) throws Exception {
        String request = "{\"task\":\"LEARN\",\"question\":\"券预算回执如何核对？\"}";
        var answer = http(reader, "POST", "/assistant/answers?release=23&q=%E5%88%B8%E9%A2%84%E7%AE%97%E5%9B%9E%E6%89%A7",
                request, csrfHeaders(reader));
        assertEquals(200, answer.statusCode(), answer.body());
        var result = json.readTree(answer.body());
        assertEquals("RETRIEVAL_ONLY", result.path("status").asText());
        assertEquals("DISABLED", result.path("reason").asText());
        var references = result.path("knowledge");
        assertTrue(references.valueStream().anyMatch(item -> "model.coupon.funding-receipt".equals(item.path("ref").path("id").asText())));
        var export = json.createObjectNode();
        export.put("snapshot", result.path("snapshot").asLong());
        var refs = export.putArray("refs");
        references.valueStream().forEach(item -> refs.add(item.path("ref")));
        String path = "/assistant/exports?release=23";
        assertEquals(204, http(reader, "POST", path, export.toString(), csrfHeaders(reader)).statusCode());
        policy.change(() -> db.update("""
                UPDATE knowledge_version v JOIN knowledge_item k ON k.id=v.item_id
                SET v.state='WITHDRAWN' WHERE k.stable_id='model.coupon.funding-receipt' AND v.version_no=1
                """));
        try {
            assertEquals(409, http(reader, "POST", path, export.toString(), csrfHeaders(reader)).statusCode());
        } finally {
            policy.change(() -> db.update("""
                    UPDATE knowledge_version v JOIN knowledge_item k ON k.id=v.item_id
                    SET v.state='DRAFT' WHERE k.stable_id='model.coupon.funding-receipt' AND v.version_no=1
                    """));
        }
    }

    private void verifyGuideWithdrawal(HttpClient reader) throws Exception {
        String flow = "/knowledge/flow.marketing.campaign-lifecycle/versions/1?release=12";
        String module = "/maps/marketing?module=module.marketing.campaign-center&release=12";
        var initial = get(reader, flow).path("flowView").path("steps");
        assertTrue(initial.get(0).has("guide"));
        policy.change(() -> db.update("""
                UPDATE knowledge_version v JOIN knowledge_item k ON k.id=v.item_id
                SET v.state='WITHDRAWN' WHERE k.stable_id='fn.campaign.publish-revision'
                """));
        try {
            var revised = get(reader, flow).path("flowView").path("steps");
            assertFalse(revised.get(0).has("guide"));
            assertTrue(revised.get(1).has("guide"));
            var guide = get(reader, module).path("module").path("guides").get(0);
            assertFalse(guide.path("chapters").valueStream().anyMatch(c -> "controls".equals(c.path("key").asText())));
        } finally {
            policy.change(() -> db.update("""
                    UPDATE knowledge_version v JOIN knowledge_item k ON k.id=v.item_id
                    SET v.state='DRAFT' WHERE k.stable_id='fn.campaign.publish-revision'
                    """));
        }
    }

    private void verifyIllustrationWithdrawal(HttpClient reader) throws Exception {
        String path = "/knowledge/model.coupon.funding-receipt/versions/1/illustration?release=23";
        var initial = http(reader, "GET", path, null, Map.of());
        assertEquals(200, initial.statusCode());
        assertEquals("image/png", initial.headers().firstValue("Content-Type").orElseThrow());
        policy.change(() -> db.update("""
                UPDATE knowledge_version v JOIN knowledge_item k ON k.id=v.item_id
                SET v.state='WITHDRAWN' WHERE k.stable_id='model.coupon.funding-receipt' AND v.version_no=1
                """));
        try {
            assertEquals(404, http(reader, "GET", path, null, Map.of()).statusCode());
        } finally {
            policy.change(() -> db.update("""
                    UPDATE knowledge_version v JOIN knowledge_item k ON k.id=v.item_id
                    SET v.state='DRAFT' WHERE k.stable_id='model.coupon.funding-receipt' AND v.version_no=1
                    """));
        }
        assertEquals(200, http(reader, "GET", path, null, Map.of()).statusCode());
    }

    private void verifySystemPackAuthorization(HttpClient owner, HttpClient reader, int latest) throws Exception {
        String path = "/maps/discovery/system-pack?module=module.discovery.campaign&purpose=RESEARCH&workspace=reference&release=" + latest;
        String preview = "{\"format\":\"PREVIEW\",\"sections\":[\"CASE\"]}";
        String download = "{\"format\":\"JSON\",\"sections\":[\"CASE\"]}";
        assertEquals(403, http(reader, "POST", path, preview, csrfHeaders(reader)).statusCode());
        assertEquals(403, http(reader, "POST", path, download, csrfHeaders(reader)).statusCode());
        var headers = csrfHeaders(owner);
        var initial = http(owner, "POST", path, preview, headers);
        assertEquals(200, initial.statusCode(), initial.body());
        assertTrue(json.readTree(initial.body()).path("ready").asBoolean(), initial.body());
        policy.change(() -> db.update("UPDATE source_record SET access_state='REVOKED' WHERE source_key='src.googleads.creative-review'"));
        try {
            var revised = http(owner, "POST", path, preview, headers);
            var result = json.readTree(revised.body());
            assertFalse(result.path("ready").asBoolean());
            assertEquals("SOURCE_RESTRICTED", result.path("issues").get(0).asText());
            assertEquals(0, result.path("members").size());
            assertFalse(revised.body().contains("creative-review"));
            assertEquals(403, http(owner, "POST", path, download, headers).statusCode());
        } finally {
            policy.change(() -> db.update("UPDATE source_record SET access_state='ALLOWED' WHERE source_key='src.googleads.creative-review'"));
        }
        assertEquals(200, http(owner, "POST", path, download, headers).statusCode());
    }

    private void verifyProjects(HttpClient owner, HttpClient reader, int release) throws Exception {
        var headers = new HashMap<>(csrfHeaders(owner));
        String key = UUID.randomUUID().toString();
        headers.put("Idempotency-Key", key);
        String initial = """
                {"goal":"逐行查回执","systems":[{"topic":"b-end","module":"module.b-end.exchange","decision":"REQUIRED"}]}
                """;
        String create = "{\"title\":\"构拟导入治理\",\"release\":" + release + ",\"context\":" + initial + "}";
        var created = http(owner, "POST", "/projects", create, headers);
        assertEquals(201, created.statusCode(), created.body());
        assertEquals(created.body(), http(owner, "POST", "/projects", create, headers).body());
        String path = "/projects/" + key;
        assertEquals(404, http(reader, "GET", path, null, Map.of()).statusCode());

        String revision = initial.replace("逐行查回执", "先查询未知结果");
        headers.put("Idempotency-Key", UUID.randomUUID().toString());
        headers.put("If-Match", "1");
        var saved = http(owner, "POST", path + "/choices", revision, headers);
        assertEquals(200, saved.statusCode(), saved.body());
        assertEquals(2, json.readTree(saved.body()).path("revision").asInt());
        assertEquals(saved.body(), http(owner, "POST", path + "/choices", revision, headers).body());
        headers.put("Idempotency-Key", UUID.randomUUID().toString());
        assertEquals(409, http(owner, "POST", path + "/choices", initial, headers).statusCode());
        assertEquals("逐行查回执", get(owner, path + "?revision=1").path("context").path("goal").asText());
        assertEquals(release, get(owner, path + "/export?revision=1").path("release").asInt());
        assertEquals(404, http(reader, "GET", path + "/export?revision=1", null, Map.of()).statusCode());
        if (release >= 46) verifyRecallRecommendations(owner, release);
    }

    private void verifyRecallRecommendations(HttpClient owner, int release) throws Exception {
        String module = "module.discovery.retrieval";
        for (String goal : List.of("召回", "搜索召回", "召回老客", "商品召回", "排除召回", "召回，必须召回老客")) {
            var body = json.writeValueAsString(Map.of("release", release, "context", Map.of("goal", goal, "systems", List.of())));
            var response = http(owner, "POST", "/projects/recommendations", body, csrfHeaders(owner));
            assertEquals(200, response.statusCode());
            var result = json.readTree(response.body());
            var matched = result.path("candidates").valueStream()
                    .filter(row -> module.equals(row.path("choice").path("module").asText())).findFirst();
            if (List.of("召回", "搜索召回", "召回，必须召回老客").contains(goal)) {
                var choice = matched.orElseThrow();
                assertEquals("RECOMMENDED", choice.path("choice").path("decision").asText());
                assertFalse(choice.path("evidence").isEmpty());
            } else {
                assertTrue(matched.isEmpty(), goal);
            }
            if ("排除召回".equals(goal)) assertTrue(result.path("excluded").valueStream()
                    .anyMatch(value -> "召回策略".equals(value.asText())));
        }
    }

    private Map<String, String> csrfHeaders(HttpClient client) throws Exception {
        var csrf = get(client, "/session/csrf");
        return Map.of("Content-Type", "application/json", csrf.path("headerName").asText(), csrf.path("token").asText());
    }

    private void login(HttpClient client, String key, String password) throws Exception {
        var csrf = get(client, "/session/csrf");
        assertEquals(200, http(client, "POST", "/session", json.writeValueAsString(Map.of("username", key, "password", password)),
                Map.of("Content-Type", "application/json", csrf.path("headerName").asText(), csrf.path("token").asText())).statusCode());
    }

    private JsonNode get(HttpClient client, String path) throws Exception {
        var response = http(client, "GET", path, null, Map.of());
        assertEquals(200, response.statusCode(), () -> path + " " + response.body());
        return json.readTree(response.body());
    }

    private HttpResponse<String> http(HttpClient client, String method, String path, String body, Map<String,String> headers)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .timeout(java.time.Duration.ofSeconds(12));
        headers.forEach(request::header);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
