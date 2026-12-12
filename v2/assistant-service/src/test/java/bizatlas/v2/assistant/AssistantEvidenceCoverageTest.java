package bizatlas.v2.assistant;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import bizatlas.contract.error.InfrastructureException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

/** 覆盖回执配额、真实缺口、取消与失权，测试材料均为构拟。 */
class AssistantEvidenceCoverageTest {
    // 线上 JSON 的小整数读为 IntNode，测试也以同一节点类型比较两份权威回执。
    private static final int RELEASE = 83;
    private static final long POLICY = 91;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String QUESTION = "维修工单进入审批的前置条件，接口超时后怎样重试？";
    private static final String WORK = "rule.maintenance.approval@2";
    private static final String REPEAT = "rule.maintenance.retry@1";
    private static final String ADJACENT = "rule.sales.retry@3";
    private static final String EXCLUDED = "case.maintenance.retry@1";
    private static final String ACTION = "维修工单审批接口超时后，须按原维修工单号查询，再按原请求键重试。";

    @Test
    void ordinaryFactAndPinnedVersionKeepTheOriginalPath() {
        assertNull(AssistantEvidenceCoverage.plan("什么是维修工单？"));
        assertNull(AssistantEvidenceCoverage.plan("维修工单详情中的单据编号字段具体是什么意思？"));
        assertNull(AssistantEvidenceCoverage.plan(QUESTION + " 只看 " + WORK));
        assertNotNull(AssistantEvidenceCoverage.plan(QUESTION));
    }

    @Test
    void usesOneBoundedRoundAndDoesNotSelectCounterexampleOrAdjacentScenario() throws Exception {
        var plan = AssistantEvidenceCoverage.plan(QUESTION);
        var original = row(WORK, "维修工单审批", "维修工单进入审批前，需要已确认维修范围。");
        var good = row(REPEAT, "维修工单接口重试", ACTION);
        var adjacent = row(ADJACENT, "销售订单付款", "付款超时须按原销售订单号在收银端发起支付。");
        var excluded = row(EXCLUDED, "维修工单接口示例", ACTION);
        excluded.withArray("answerPointExclusions").addObject().put("startCodePoint", 0)
                .put("endCodePoint", ACTION.codePointCount(0, ACTION.length()));
        var queries = new ArrayList<String>();
        var result = plan.supplement(RELEASE, List.of(WORK, ADJACENT, REPEAT), List.of(WORK), List.of(original),
                (question, limit, timeout) -> {
                    queries.add(question);
                    assertEquals(4, limit);
                    assertTrue(timeout.compareTo(Duration.ofSeconds(1)) <= 0);
                    assertTrue(question.contains("超时"));
                    assertTrue(question.contains("维修工单"));
                    return List.of(WORK, ADJACENT, EXCLUDED, REPEAT);
                }, (refs, timeout) -> {
                    assertEquals(List.of(ADJACENT, REPEAT, EXCLUDED), refs);
                    assertTrue(timeout.compareTo(Duration.ofMillis(2500)) <= 0);
                    return List.of(adjacent, good, excluded);
                });
        assertEquals(1, queries.size());
        assertEquals(List.of(REPEAT), result.references());
        assertEquals(List.of(good), result.rows());
    }

    @Test
    void coveredQuestionSkipsTheSupplement() throws Exception {
        var original = row(WORK, "维修工单审批重试", "维修工单进入审批前，需要已确认维修范围。" + ACTION);
        var result = AssistantEvidenceCoverage.plan(QUESTION).supplement(RELEASE, List.of(WORK), List.of(WORK), List.of(original),
                (query, limit, timeout) -> fail("已有合规原句，无需补查"), (refs, timeout) -> fail("无需补读"));
        assertTrue(result.rows().isEmpty());
    }

    @Test
    void optionalDeadlineFallsBackButCancellationAndAuthorizationStillPropagate() throws Exception {
        var plan = AssistantEvidenceCoverage.plan(QUESTION);
        var candidates = List.of(WORK, REPEAT);
        var initial = List.of(WORK);
        var original = List.<JsonNode>of(row(WORK, "维修审批", "维修工单进入审批前，需要已确认维修范围。"));
        var unavailable = plan.supplement(RELEASE, candidates, initial, original,
                (query, limit, timeout) -> { throw new HttpTimeoutException("慢查询"); },
                (refs, timeout) -> { throw new HttpTimeoutException("慢读回"); });
        assertTrue(unavailable.rows().isEmpty());
        assertThrows(InterruptedException.class, () -> plan.supplement(RELEASE, candidates, initial, original,
                (query, limit, timeout) -> { throw new InterruptedException(); }, (refs, timeout) -> fail()));
        assertThrows(ReferenceAnswer.EvidenceUnavailable.class,
                () -> plan.supplement(RELEASE, candidates, initial, original, (query, limit, timeout) -> List.of(),
                        (refs, timeout) -> { throw new ReferenceAnswer.EvidenceUnavailable(403); }));
        assertThrows(InfrastructureException.class, () -> plan.supplement(RELEASE, candidates, initial, original,
                (query, limit, timeout) -> List.of(),
                (refs, timeout) -> { throw new InfrastructureException(AssistantErrorCode.AUTHORITY_EVIDENCE_MISMATCH); }));
    }

    @Test
    void excludesExtraCandidatesFromTheFourSourceDisclosure() {
        var primary = List.<JsonNode>of(row(WORK, "首选", ACTION), row(ADJACENT, "第二候选", ACTION),
                row(EXCLUDED, "第三候选", ACTION), row("rule.maintenance.reserve@1", "末位候选", "。"));
        var complement = row(REPEAT, "补充依据", ACTION);
        var supplement = new AssistantEvidenceCoverage.Supplement(List.of(REPEAT), List.of(complement));
        assertEquals(List.of(primary.get(0), primary.get(1), primary.get(2), complement),
                AssistantEvidenceCoverage.forDisclosure(primary, supplement, 4, QUESTION, null));

        var unique = row("rule.maintenance.reserve@1", "维修工单接口重试",
                "维修工单接口超时后，须按原编号核对审批任务和已提交凭证。");
        var withUnique = List.of(primary.get(0), primary.get(1), primary.get(2), unique);
        assertTrue(ReferenceBusinessAnswer.localQuestionPoints(withUnique, QUESTION, false).stream()
                .anyMatch(point -> point.reference().equals(unique.path("reference"))));
        assertEquals(withUnique, AssistantEvidenceCoverage.forDisclosure(withUnique, supplement, 4, QUESTION, null));
    }

    @Test
    void recheckUsesBothExactBatchesAndRejectsChangedPolicyOrSource() throws Exception {
        var primary = row(WORK, "维修工单审批", "维修工单进入审批前，需要已确认维修范围。");
        var secondary = row(REPEAT, "维修工单接口重试", ACTION);
        var rereadEpoch = new AtomicLong(POLICY);
        var currentEpoch = new AtomicLong(POLICY);
        var supplementalStatus = new AtomicInteger(200);
        var calls = new CopyOnWriteArrayList<List<String>>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v2/knowledge/reference/releases/83/answer-evidence", exchange -> {
            var refs = JSON.readTree(exchange.getRequestBody()).path("references").valueStream()
                    .map(JsonNode::asText).toList();
            calls.add(refs);
            boolean root = refs.equals(List.of(WORK));
            if (!root && supplementalStatus.get() != 200) {
                exchange.sendResponseHeaders(supplementalStatus.get(), -1);
                exchange.close();
                return;
            }
            byte[] response = JSON.writeValueAsString(JSON.createObjectNode().put("sequence", RELEASE)
                    .put("policyEpoch", root ? POLICY : rereadEpoch.get())
                    .set("evidence", JSON.createArrayNode().add(root ? primary : secondary))).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            try (var body = exchange.getResponseBody()) {
                body.write(response);
            }
        });
        server.createContext("/api/v2/knowledge/reference/releases/83/memberships/verify", exchange -> {
            byte[] response = JSON.writeValueAsBytes(JSON.createObjectNode().put("sequence", RELEASE)
                    .put("policyEpoch", currentEpoch.get()).set("members", JSON.createArrayNode()));
            exchange.sendResponseHeaders(200, response.length);
            try (var body = exchange.getResponseBody()) {
                body.write(response);
            }
        });
        server.start();
        var origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        try (var transport = ReferenceAssistant.transport()) {
            var primaryRows = List.<JsonNode>of(primary);
            var supplement = new AssistantEvidenceCoverage.Supplement(List.of(REPEAT), List.of(secondary));
            assertTrue(ReferenceAnswer.verifyCoverage(RELEASE, List.of(WORK), primaryRows, supplement,
                    "fixture", transport, origin, POLICY, 0));
            assertEquals(List.of(List.of(WORK), List.of(REPEAT)), calls);
            rereadEpoch.incrementAndGet();
            assertThrows(GraphExplanation.SourceChanged.class, () -> ReferenceAnswer.verifyCoverage(RELEASE, List.of(WORK),
                    primaryRows, supplement, "fixture", transport, origin, POLICY, 0));
            rereadEpoch.set(POLICY);
            var altered = new AssistantEvidenceCoverage.Supplement(List.of(REPEAT), List.of(secondary.deepCopy().put("excerpt", "已改写")));
            assertThrows(GraphExplanation.SourceChanged.class, () -> ReferenceAnswer.verifyCoverage(RELEASE, List.of(WORK),
                    primaryRows, altered, "fixture", transport, origin, POLICY, 0));
            supplementalStatus.set(503);
            assertFalse(ReferenceAnswer.verifyCoverage(RELEASE, List.of(WORK), primaryRows, supplement,
                    "fixture", transport, origin, POLICY, 0));
            currentEpoch.incrementAndGet();
            assertThrows(GraphExplanation.SourceChanged.class, () -> ReferenceAnswer.verifyCoverage(RELEASE, List.of(WORK),
                    primaryRows, supplement, "fixture", transport, origin, POLICY, 0));
            supplementalStatus.set(403);
            assertEquals(403, assertThrows(ReferenceAnswer.EvidenceUnavailable.class, () -> ReferenceAnswer.verifyCoverage(
                    RELEASE, List.of(WORK), primaryRows, supplement, "fixture", transport, origin, POLICY, 0)).status);
        } finally {
            server.stop(0);
        }
    }

    private static tools.jackson.databind.node.ObjectNode row(String exact, String title, String excerpt) {
        var node = JSON.createObjectNode().put("title", title).put("excerpt", excerpt).put("truncated", false)
                .put("inputSha256", "a".repeat(64));
        node.putObject("reference").put("sequence", RELEASE).put("knowledgeId", exact.split("@")[0])
                .put("version", Integer.parseInt(exact.split("@")[1]));
        node.putArray("answerPointExclusions");
        return node;
    }
}
