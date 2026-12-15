package bizatlas.v2.assistant;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import bizatlas.contract.error.ValidationException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

/** 用真实 Spring AI 适配和回环工具验证出站计划、授权和部分证据交付。 */
class NaturalToolOrchestrationTest {
    private static final long RELEASE = 81;
    private static final String ROOT = "rule.example.capacity@1";
    private static final String MISSING = "cap.example.missing@1";
    private static final String TARGET = "cap.example.schedule@1";
    private static final String PLAN = "cap.example.plan@1";
    private static final String WORK = "cap.example.work@1";
    private static final String TECHNIQUE = "tech.example.feedback@1";
    private static final String FOCUSED_TOPIC = "model.example.dispatch@1";
    private static final String FOCUSED_RULE = "rule.example.dispatch.handoff@1";
    private static final String FOCUSED_ACTION = "fn.example.dispatch.handoff@1";
    private static final String FOCUSED_TECHNIQUE = "tech.example.dispatch@1";
    private static final String FOCUSED_SCENARIO = "scn.example.dispatch.handoff@1";
    private static final String QUESTION = "构拟排程：核对产能规则以及上下游关系。";
    private static final String SAFE_SCOPES = "assistant.explain assistant.tools.read assistant.model.external assistant.model.openai "
            + "knowledge.search.read knowledge.membership.read knowledge.assistant.context";
    private static final String LOCAL_TOKEN = "fixture-current-caller";
    private static final String PROVIDER_FIXTURE_KEY = "fixture-provider-key";
    private static final String MODEL = "fixture-model";
    private static final Instant NOW = Instant.parse("2026-12-11T00:01:00Z");
    private static final List<AssistantReadTools.ReadTool> ALLOWED = List.of(AssistantReadTools.ReadTool.values());
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir Path work;

    @Test
    void selectsThreeActualAdaptersAndSharesOneLocalSearchWithoutSendingEvidence() throws Exception {
        try (var fixture = new Fixture(work); var client = ReferenceAssistant.transport()) {
            var usage = new ArrayList<AssistantModel.Usage>();
            var result = AssistantReadTools.readMultiple(RELEASE, QUESTION, caller(), true, usage::add, client,
                    fixture.origins(), fixture.router());
            assertEquals(AssistantReadTools.Status.EVIDENCE, result.status());
            assertEquals(List.of("search_reference_knowledge", "read_reference_version", "read_reference_path"),
                    result.results().stream().map(AssistantReadTools.ToolEvidence::tool).toList());
            assertEquals(1, fixture.searches.get());
            assertEquals(2, fixture.graphReads.get());
            assertEquals(3, fixture.policies.get());
            assertEquals(1, usage.size());
            assertEquals(usage.getFirst(), result.selectionModel());
            assertEquals(51, result.selectionModel().inputTokens());
            var graph = (JsonNode) result.results().getLast().evidence();
            var edge = graph.path("paths").path(0).path("edges").path(0);
            assertEquals(ROOT, edge.path("source").asString());
            assertEquals(TARGET, edge.path("target").asString());
            assertEquals("RELATED_TO", edge.path("type").asString());
            assertEquals("PUBLISHED", edge.at("/conditions/planState/0").asString());
            var answer = result.answer();
            assertEquals(LocalToolAnswer.Status.VERIFIED_EVIDENCE, answer.status());
            assertEquals("仅使用已确认资源。", answer.points().getFirst().quote());
            assertEquals(ROOT.split("@")[0], answer.points().getFirst().reference().path("knowledgeId").asString());
            assertEquals("a".repeat(64), answer.points().getFirst().sourceLocation().inputSha256());
            assertEquals(0, answer.points().getFirst().sourceLocation().startCodePoint());
            assertEquals(9, answer.points().getFirst().sourceLocation().endCodePoint());
            assertEquals("排程回执必须使用原计划版本。", answer.points().getLast().quote());
            assertEquals(TARGET.split("@")[0], answer.points().getLast().reference().path("knowledgeId").asString());
            assertEquals(edge.path("conditions"), answer.relationships().getFirst().conditions());
            assertEquals(ROOT, answer.relationships().getFirst().source());
            assertEquals(TARGET, answer.relationships().getFirst().target());
            var response = JSON.valueToTree(result);
            assertEquals("仅使用已确认资源。", response.at("/results/1/evidence/excerpt").asString());
            assertFalse(response.at("/results/1/evidence").has("row"));
            assertEquals("VERIFIED_EVIDENCE", response.at("/answer/status").asString());
            assertEquals("LOCAL_TOOL_ANSWER", response.at("/answer/mode").asString());

            var delivered = fixture.providerBody.get();
            assertEquals(QUESTION, delivered.path("messages").path(1).path("content").asString());
            assertEquals("required", delivered.path("tool_choice").asString());
            assertEquals(4, delivered.path("tools").size());
            assertTrue(delivered.path("tools").valueStream().allMatch(tool ->
                    tool.path("function").path("parameters").path("properties").isEmpty()));
            for (String local : List.of(ROOT, TARGET, LOCAL_TOKEN, "已确认资源", "planState")) {
                assertFalse(delivered.toString().contains(local));
            }
            assertEquals(1, Files.readAllLines(work.resolve("ledger")).size());

            var exhausted = AssistantReadTools.readMultiple(RELEASE, QUESTION, caller(), true, ignored -> {}, client,
                    fixture.origins(), fixture.router());
            assertEquals(AssistantReadTools.Status.NEEDS_INPUT, exhausted.status());
            assertNull(exhausted.selectionModel());
            assertEquals(1, fixture.providerCalls.get());
            assertEquals(1, fixture.searches.get());
        }
    }

    @Test
    void usesTheActualEndOfAThreeHopPathForExactAuthorityEvidence() throws Exception {
        try (var fixture = new Fixture(work); var client = ReferenceAssistant.transport()) {
            fixture.threeHopGraph = true;
            var result = AssistantReadTools.readMultiple(RELEASE, QUESTION, caller(), true, ignored -> {}, client,
                    fixture.origins(), fixture.router());
            assertEquals(AssistantReadTools.Status.EVIDENCE, result.status());
            assertEquals(LocalToolAnswer.Status.VERIFIED_EVIDENCE, result.answer().status());
            assertEquals(3, result.answer().relationships().size());
            assertEquals(ROOT, result.answer().relationships().getFirst().source());
            assertEquals(TARGET, result.answer().relationships().getLast().target());
            assertEquals(List.of("rule.example.capacity", "cap.example.schedule"), result.answer().points().stream()
                    .map(point -> point.reference().path("knowledgeId").asString()).toList());
            assertEquals(List.of(TARGET), fixture.lastExactReferences.get());
            assertEquals(2, fixture.exactReads.get());
        }
    }

    @Test
    void keepsSupportedTextButMarksMissingRelationshipAsPartial() throws Exception {
        try (var fixture = new Fixture(work); var client = ReferenceAssistant.transport()) {
            fixture.graphStatus.set(503);
            var result = AssistantReadTools.readMultiple(RELEASE, QUESTION, caller(), true, ignored -> {}, client,
                    fixture.origins(), fixture.router());
            assertEquals(AssistantReadTools.Status.PARTIAL_EVIDENCE, result.status());
            assertEquals(AssistantReadTools.Omission.UNAVAILABLE, result.omissions().getFirst().code());
            assertEquals(LocalToolAnswer.Status.PARTIAL_EVIDENCE, result.answer().status());
            assertEquals(1, result.answer().points().size());
            assertTrue(result.answer().relationships().isEmpty());
        }
    }

    @Test
    void permitsOnlyCurrentExactKnowledgeAndDiscardsUnauthorizedGraphCompanions() throws Exception {
        try (var fixture = new Fixture(work); var client = ReferenceAssistant.transport()) {
            ReferenceAnswer.requireVisibleKnowledge(RELEASE, ROOT, LOCAL_TOKEN, client, fixture.origin);
            assertEquals(404, assertThrows(ReferenceAnswer.EvidenceUnavailable.class, () ->
                    ReferenceAnswer.requireVisibleKnowledge(RELEASE, ROOT.replace("@1", "@2"), LOCAL_TOKEN,
                            client, fixture.origin)).status);
            fixture.companionStatus.set(403);
            assertEquals(403, assertThrows(ReferenceAnswer.EvidenceUnavailable.class, () -> AssistantReadTools.readMultiple(
                    RELEASE, QUESTION, caller(), true, ignored -> {}, client, fixture.origins(), fixture.router())).status);
            assertEquals(2, fixture.exactReads.get());
        }
    }

    @Test
    void keepsActualRefundUnknownWithoutSendingTheQuestion() throws Exception {
        try (var fixture = new Fixture(work); var client = ReferenceAssistant.transport()) {
            for (String question : List.of("这单实际退款多少？", "工单 WO-493 已经关闭了吗？", "请核实这笔退款是否到账？")) {
                var result = AssistantReadTools.readMultiple(RELEASE, question, caller(), true, ignored -> {}, client,
                        fixture.origins(), fixture.router());
                assertEquals(LocalToolAnswer.Status.INSUFFICIENT_EVIDENCE, result.answer().status());
                assertEquals(ReferenceAnswerScope.MissingCode.BUSINESS_RECORD_NOT_VERIFIED, result.answer().missingEvidence().code());
                assertTrue(result.results().isEmpty());
            }
            assertEquals(0, fixture.providerCalls.get());
            assertEquals(0, fixture.searches.get());
        }
    }

    @Test
    void returnsTypedLocalRefundTrialAndKeepsActualAmountsUnknown() throws Exception {
        try (var fixture = new Fixture(work); var client = ReferenceAssistant.transport()) {
            String question = "模拟合格行120元和80元，订单券减免30元，另有运费，只退80元商品行，如何试算退款基数？";
            var result = AssistantReadTools.readMultiple(RELEASE, question, caller(SAFE_SCOPES + " assistant.calculate"),
                    true, ignored -> {}, client, fixture.origins(), fixture.router());
            assertEquals(LocalToolAnswer.Status.VERIFIED_EVIDENCE, result.answer().status());
            var refund = (CouponRefundTrial.Trial) result.results().getFirst().evidence();
            assertEquals(CouponRefundTrial.Status.CALCULATED, refund.status());
            var base = refund.amounts().get(2);
            assertEquals(CouponRefundTrial.AmountType.REFUND_BASE, base.type());
            assertEquals("68", base.amount());
            assertEquals("CNY", base.currency());
            assertEquals(CouponRefundTrial.AmountState.CALCULATED, base.state());
            assertTrue(refund.amounts().subList(3, 6).stream().allMatch(amount ->
                    amount.state() == CouponRefundTrial.AmountState.UNKNOWN && amount.amount() == null));
            assertEquals(2, fixture.exactReads.get());
            assertEquals(0, fixture.providerCalls.get());
            assertEquals(0, fixture.searches.get());
        }
    }

    @Test
    void matchesReverseRankedAndNonFirstCandidatesWithoutChangingEdgeOrientation() throws Exception {
        try (var fixture = new Fixture(work); var client = ReferenceAssistant.transport()) {
            var ranked = List.of(MISSING, TARGET, ROOT);
            var verified = GraphReference.rankedPath(client, fixture.origin, RELEASE, ranked, LOCAL_TOKEN, true);
            assertEquals(6, fixture.graphReads.get());
            assertEquals(ROOT, verified.at("/paths/0/edges/0/source").asString());
            assertEquals(TARGET, verified.at("/paths/0/edges/0/target").asString());
            assertEquals(404, assertThrows(GraphReference.EvidenceUnavailable.class, () -> GraphReference.rankedPath(
                    client, fixture.origin, RELEASE, List.of(TARGET, ROOT), LOCAL_TOKEN, false)).status);
        }
    }

    @Test
    void rechecksPolicyBeforeReadsAndDoesNotDiscloseChangedResults() throws Exception {
        try (var fixture = new Fixture(work); var client = ReferenceAssistant.transport()) {
            fixture.changedPolicyAt.set(2);
            assertThrows(GraphExplanation.SourceChanged.class, () -> AssistantReadTools.readMultiple(RELEASE, QUESTION,
                    caller(), true, ignored -> {}, client, fixture.origins(), fixture.router()));
            assertEquals(1, fixture.providerCalls.get());
            assertEquals(0, fixture.searches.get());
        }
    }

    @Test
    void rejectsTheWholeTruncatedPlanAndRetainsSupplierUsage() throws Exception {
        try (var fixture = new Fixture(work); var client = ReferenceAssistant.transport()) {
            fixture.finishReason.set("length");
            var usage = new ArrayList<AssistantModel.Usage>();
            var result = AssistantReadTools.readMultiple(RELEASE, QUESTION, caller(), true, usage::add, client,
                    fixture.origins(), fixture.router());
            assertEquals(AssistantReadTools.Status.NEEDS_INPUT, result.status());
            assertTrue(result.results().isEmpty());
            assertEquals(0, fixture.searches.get());
            assertEquals(0, fixture.exactReads.get());
            assertEquals(0, fixture.graphReads.get());
            assertEquals(1, fixture.providerCalls.get());
            assertEquals(1, usage.size());
            assertEquals(usage.getFirst(), result.selectionModel());
        }
    }

    @Test
    void naturalCrossSystemHandoffsUseOnlyAuthorizedLocalToolsWithoutModelScope() throws Exception {
        String handoff = "APS有限排程发布后，MES如何回传已开工工序和利用哪个生效版本？";
        try (var fixture = new Fixture(work, handoff, 384); var client = ReferenceAssistant.transport()) {
            String scopes = "assistant.explain assistant.tools.read knowledge.search.read knowledge.membership.read knowledge.assistant.context";
            var result = AssistantReadTools.readMultiple(RELEASE, handoff, caller(scopes), true, ignored -> fail("没有模型调用"),
                    client, fixture.origins(), fixture.router());
            assertEquals(AssistantReadTools.Status.EVIDENCE, result.status());
            assertEquals(3, result.results().size());
            assertEquals(LocalToolAnswer.Mode.LOCAL_TOOL_ANSWER, result.answer().mode());
            assertNull(result.selectionModel());
            assertEquals(1, fixture.searches.get());
            assertEquals(0, fixture.providerCalls.get());
            assertFalse(ConversationGraph.handoffRequested("MES 回执未确认时怎么办？"));

            fixture.finishReason.set("length");
            var attempted = AssistantReadTools.readMultiple(RELEASE, handoff, caller(), true, ignored -> {},
                    client, fixture.origins(), fixture.router());
            assertEquals(AssistantReadTools.Status.EVIDENCE, attempted.status());
            assertEquals(LocalToolAnswer.Mode.LOCAL_TOOL_ANSWER, attempted.answer().mode());
            assertEquals(ModelErrorCode.RESPONSE_LIMIT_EXCEEDED.code(), attempted.selectionFailure());
            assertNotNull(attempted.selectionModel());
            assertEquals(2, fixture.searches.get());
            assertEquals(1, fixture.providerCalls.get());
        }
    }

    @Test
    void crossSystemHandoffReadsVerifiedIntermediateStepsAndDeeperLexicalEvidence() throws Exception {
        String handoff = "APS有限排程改排后，MES怎样回传工序执行和拒绝结果？";
        try (var fixture = new Fixture(work, handoff, 384); var client = ReferenceAssistant.transport()) {
            fixture.threeHopGraph = true;
            fixture.handoffAlternates = true;
            String scopes = "assistant.explain assistant.tools.read knowledge.search.read knowledge.membership.read knowledge.assistant.context";
            var result = AssistantReadTools.readMultiple(RELEASE, handoff, caller(scopes), true, ignored -> fail("没有模型调用"),
                    client, fixture.origins(), fixture.router());
            assertEquals(AssistantReadTools.Status.EVIDENCE, result.status());
            assertEquals(List.of(ROOT, MISSING, TARGET, "cap.example.unrelated@1"), result.results().getFirst().evidence());
            assertEquals(List.of(TARGET, PLAN, TECHNIQUE, WORK), fixture.lastExactReferences.get());
            assertEquals(LocalToolAnswer.Status.VERIFIED_EVIDENCE, result.answer().status());
            var primary = (AssistantReadTools.ExactEvidence) result.results().get(1).evidence();
            assertEquals("仅使用已确认资源。", primary.row().path("excerpt").asString());
            var points = result.answer().points();
            assertFalse(points.stream().anyMatch(point -> point.quote().contains("已确认资源")));
            assertTrue(points.stream().anyMatch(point -> point.quote().contains("已开工工序")));
            assertTrue(points.stream().anyMatch(point -> point.quote().contains("逐工序")));
            assertTrue(points.stream().anyMatch(point -> point.quote().contains("拒绝时仍保留原有效排程")));
            assertFalse(points.stream().anyMatch(point -> point.quote().contains("仓库温湿度")));
            assertEquals(3, result.answer().relationships().size());
            assertEquals(1, fixture.searches.get());
            assertEquals(2, fixture.exactReads.get());
            assertEquals(0, fixture.providerCalls.get());
        }
    }

    @Test
    void findsTypedHandoffEvidenceEvenWhenOriginalCandidatesFavorFaultsAndGenericPlanning() throws Exception {
        String handoff = "设备停机要改排，APS怎么下发排程，MES要回传什么？";
        try (var fixture = new Fixture(work, handoff, 384); var client = ReferenceAssistant.transport()) {
            fixture.focusedRecall = true;
            String scopes = "assistant.explain assistant.tools.read knowledge.search.read knowledge.membership.read knowledge.assistant.context";
            var result = AssistantReadTools.readMultiple(RELEASE, handoff, caller(scopes), true, ignored -> fail("没有模型调用"),
                    client, fixture.origins(), fixture.router());
            assertEquals(1, fixture.searches.get());
            assertEquals(2, fixture.focusedSearches.get());
            assertEquals(List.of(FOCUSED_RULE, FOCUSED_ACTION, FOCUSED_TECHNIQUE, FOCUSED_SCENARIO), result.results().getFirst().evidence());
            assertEquals(2, fixture.exactReads.get());
            assertTrue(fixture.lastExactReferences.get().contains(FOCUSED_TECHNIQUE));
            var points = result.answer().points();
            assertEquals(LocalToolAnswer.Status.VERIFIED_EVIDENCE, result.answer().status());
            assertTrue(points.stream().anyMatch(point -> point.quote().contains("已开工工序")));
            assertTrue(points.stream().anyMatch(point -> point.quote().contains("逐工序")));
            assertTrue(points.stream().anyMatch(point -> point.quote().contains("拒绝时仍保留原计划版本")));
            var edge = result.answer().relationships().getFirst();
            assertEquals(FOCUSED_RULE, edge.source());
            assertEquals(FOCUSED_ACTION, edge.target());
            assertEquals("GOVERNS", edge.type());
            assertEquals(1, fixture.graphReads.get());
            assertEquals(0, fixture.providerCalls.get());
        }
    }

    @Test
    void focusedHandoffFallsBackToTheOriginalGraphWhenThePriorityPairHasNoPath() throws Exception {
        String handoff = "APS改排后，MES怎样接收计划并回执？";
        try (var fixture = new Fixture(work, handoff, 384); var client = ReferenceAssistant.transport()) {
            fixture.focusedRecall = true;
            fixture.focusedPath = false;
            fixture.threeHopGraph = true;
            String scopes = "assistant.explain assistant.tools.read knowledge.search.read knowledge.membership.read knowledge.assistant.context";
            var result = AssistantReadTools.readMultiple(RELEASE, handoff, caller(scopes), true, ignored -> fail("没有模型调用"),
                    client, fixture.origins(), fixture.router());
            assertEquals(3, result.answer().relationships().size());
            assertEquals(ROOT, result.answer().relationships().getFirst().source());
            assertEquals(TARGET, result.answer().relationships().getLast().target());
            assertTrue(fixture.lastExactReferences.get().contains(TARGET));
            assertTrue(fixture.lastExactReferences.get().contains(FOCUSED_ACTION));
            assertTrue(fixture.lastExactReferences.get().contains(FOCUSED_TECHNIQUE));
            assertTrue(fixture.graphReads.get() <= 12);
        }
    }

    @Test
    void anotherCrossSystemHandoffKeepsOriginalRecallEvenWithAGenericSchedulingCandidate() throws Exception {
        String handoff = "ERP与WMS如何交接改排之后的工序领货回执？";
        try (var fixture = new Fixture(work, handoff, 384); var client = ReferenceAssistant.transport()) {
            fixture.focusedRecall = true;
            String scopes = "assistant.explain assistant.tools.read knowledge.search.read knowledge.membership.read knowledge.assistant.context";
            var result = AssistantReadTools.readMultiple(RELEASE, handoff, caller(scopes), true, ignored -> fail("没有模型调用"),
                    client, fixture.origins(), fixture.router());
            assertEquals(0, fixture.focusedSearches.get());
            assertEquals(List.of(ROOT, MISSING, TARGET, FOCUSED_TOPIC), result.results().getFirst().evidence());
            assertEquals(ROOT, result.answer().relationships().getFirst().source());
        }
    }

    @Test
    void supplementDeclinesUnanchoredFamiliesAndPropagatesAuthorizationDenials() throws Exception {
        assertEquals(List.of(), HandoffRecall.focused("APS怎样根据MES的反馈修订排程资源日历？", List.of(FOCUSED_TOPIC),
                query -> fail("资源日历不触发发布和逐工序回执词表")));
        String question = "APS改排后，MES如何接收回执？";
        assertEquals(List.of(), HandoffRecall.focused(question, List.of(ROOT), query -> List.of(FOCUSED_RULE, FOCUSED_ACTION)));
        assertEquals(List.of(), HandoffRecall.focused(question, List.of(FOCUSED_TOPIC), query -> {
            throw new java.net.ConnectException();
        }));
        var rejected = assertThrows(ReferenceAnswer.EvidenceUnavailable.class,
                () -> HandoffRecall.focused(question, List.of(FOCUSED_TOPIC), query -> {
                    throw new ReferenceAnswer.EvidenceUnavailable(403);
                }));
        assertEquals(403, rejected.status);
    }

    @Test
    void automaticHandoffWithOnlyAnUnrelatedPrimaryDoesNotClaimVerifiedAnswerPoints() throws Exception {
        String handoff = "APS改排后，MES怎样回传工序执行和拒绝结果？";
        try (var fixture = new Fixture(work, handoff, 384); var client = ReferenceAssistant.transport()) {
            fixture.graphStatus.set(404);
            String scopes = "assistant.explain assistant.tools.read knowledge.search.read knowledge.membership.read knowledge.assistant.context";
            var result = AssistantReadTools.readMultiple(RELEASE, handoff, caller(scopes), true, ignored -> fail("没有模型调用"),
                    client, fixture.origins(), fixture.router());
            assertEquals(AssistantReadTools.Status.PARTIAL_EVIDENCE, result.status());
            assertEquals(LocalToolAnswer.Status.INSUFFICIENT_EVIDENCE, result.answer().status());
            assertTrue(result.answer().points().isEmpty());
            assertEquals(2, result.results().size());
            assertEquals(0, fixture.providerCalls.get());
        }
    }

    @Test
    void treatsChangedGraphPolicyAsAConflictEvenWithIdenticalExactCardReceipts() throws Exception {
        try (var fixture = new Fixture(work); var client = ReferenceAssistant.transport()) {
            fixture.changedPolicyAt.set(2);
            var refs = List.of(ROOT);
            long policy = AssistantReadTools.policy(RELEASE, client, LOCAL_TOKEN, fixture.origin);
            var original = ReferenceAnswer.evidence(RELEASE, refs, LOCAL_TOKEN, client, fixture.origin, java.time.Duration.ofSeconds(1));
            assertThrows(GraphExplanation.SourceChanged.class, () ->
                    ReferenceAnswer.verifySources(RELEASE, refs, original, LOCAL_TOKEN, client, fixture.origin, policy));
            assertEquals(2, fixture.exactReads.get());
            assertEquals(2, fixture.policies.get());
        }
    }

    @Test
    void anIncreasedToolCapRequiresItsOwnPayloadApprovalAndReachesTheProvider() throws Exception {
        try (var oldGrant = new Fixture(Files.createDirectory(work.resolve("old")), QUESTION, 384);
             var newGrant = new Fixture(Files.createDirectory(work.resolve("new")), QUESTION, 768);
             var client = ReferenceAssistant.transport()) {
            var denied = AssistantReadTools.readMultiple(RELEASE, QUESTION, caller(), true, ignored -> fail("没有有效批准"),
                    client, oldGrant.origins(), oldGrant.router(768));
            assertEquals(AssistantReadTools.Status.NEEDS_INPUT, denied.status());
            assertEquals(0, oldGrant.providerCalls.get());
            assertTrue(Files.readAllLines(oldGrant.folder.resolve("ledger")).isEmpty());
            var granted = AssistantReadTools.readMultiple(RELEASE, QUESTION, caller(), true, ignored -> {},
                    client, newGrant.origins(), newGrant.router(768));
            assertEquals(AssistantReadTools.Status.EVIDENCE, granted.status());
            assertEquals(1, newGrant.providerCalls.get());
            assertEquals(768, newGrant.providerBody.get().path("max_completion_tokens").asInt());
            var payload = ModelDispatchApproval.payload(AssistantModelRouter.toolPayloadBinding(Long.toString(RELEASE), 768),
                    ReferenceAssistant.prompt(AssistantReadTools.MULTIPLE_PROMPT), QUESTION, AssistantReadTools.naturalDefinitions(ALLOWED));
            assertEquals(0, BigDecimal.valueOf(payload.inputTokens() + 768L).movePointLeft(6).compareTo(
                    ModelDispatchApproval.snapshot(newGrant.folder.resolve("ledger")).getFirst().usd()));
        }
    }

    @Test
    void discardsTheComposedAnswerWhenPolicyChangesAfterTheToolReads() throws Exception {
        try (var fixture = new Fixture(work); var client = ReferenceAssistant.transport()) {
            fixture.changedPolicyAt.set(3);
            var usage = new ArrayList<AssistantModel.Usage>();
            assertThrows(GraphExplanation.SourceChanged.class, () -> AssistantReadTools.readMultiple(RELEASE, QUESTION,
                    caller(), true, usage::add, client, fixture.origins(), fixture.router()));
            assertEquals(1, fixture.searches.get());
            assertEquals(2, fixture.exactReads.get());
            assertEquals(2, fixture.graphReads.get());
            assertEquals(3, fixture.policies.get());
            // 已产生的供应商用量仍需对账，即使最后的授权复核中止证据披露。
            assertEquals(1, usage.size());
            assertEquals(1, Files.readAllLines(work.resolve("ledger")).size());
        }
    }

    @Test
    void keepsGraphAuthorizationFailureVisibleEvenWithSearchAndExactEvidence() throws Exception {
        try (var fixture = new Fixture(work); var client = ReferenceAssistant.transport()) {
            fixture.graphStatus.set(403);
            assertEquals(403, assertThrows(GraphReference.EvidenceUnavailable.class, () ->
                    AssistantReadTools.readMultiple(RELEASE, QUESTION, caller(), true, ignored -> {}, client,
                            fixture.origins(), fixture.router())).status);
            assertEquals(1, fixture.graphReads.get());
        }
    }

    @Test
    void rejectsAnInjectedArgumentARepeatedActionAndPrivateOrUndeclaredTools() {
        var search = call("search_reference_knowledge", "{}");
        var graph = call("read_reference_path", "{}");
        var forbidden = call("read_project_revision", "{}");
        var injection = call("read_reference_version", "{\"reference\":\"" + ROOT + "\"}");
        var decline = call("decline_reference_tools", "{}");
        for (var plan : List.of(List.of(search, search), List.of(search, injection), List.of(search, forbidden),
                List.of(search, graph, graph, graph), List.of(search, decline))) {
            assertThrows(ValidationException.class,
                    () -> AssistantReadTools.selectNaturalTools(QUESTION, ALLOWED, mockPlanner(plan)));
        }
        for (String bad : List.of("{", "{} {}", "{\"a\":1,\"a\":2}")) {
            var invalid = call("search_reference_knowledge", bad);
            var failure = assertThrows(ValidationException.class,
                    () -> AssistantReadTools.selectNaturalTools(QUESTION, ALLOWED, mockPlanner(List.of(invalid))));
            assertEquals(ModelErrorCode.TOOL_ARGUMENTS_INVALID, failure.error());
        }
        assertThrows(ValidationException.class, () -> AssistantReadTools.selectNaturalTools(QUESTION,
                List.of(AssistantReadTools.ReadTool.SEARCH), mockPlanner(List.of(search, graph))));
        assertTrue(assertDoesNotThrow(() -> AssistantReadTools.selectNaturalTools(QUESTION, ALLOWED,
                mockPlanner(List.of(decline)))).isEmpty());
    }

    private static Jwt caller() {
        return caller(SAFE_SCOPES);
    }

    private static Jwt caller(String scopes) {
        return Jwt.withTokenValue(LOCAL_TOKEN).header("alg", "RS256").subject("fixture")
                .issuedAt(NOW).expiresAt(NOW.plusSeconds(120)).claim("scope", scopes).build();
    }

    private static AssistantMessage.ToolCall call(String name, String args) {
        return new AssistantMessage.ToolCall(name, "function", name, args);
    }

    private static AssistantModel mockPlanner(List<AssistantMessage.ToolCall> plan) {
        var reply = AssistantMessage.builder().content("").toolCalls(plan).build();
        return new SpringAssistantModel(prompt -> new ChatResponse(List.of(new Generation(reply))), JSON,
                AssistantModelRouter.Provider.DEEPSEEK, null, MODEL, false, ignored -> {}, definitions -> DeepSeekAssistantModel.tools(definitions, SpringAssistantModel.TOOL_OUTPUT_TOKENS));
    }

    /** 回环模拟供应商及各业务接口；每个分支检查实际调用使用的身份和不可越权的定向边。 */
    private static final class Fixture implements AutoCloseable {
        private final HttpServer server;
        private final URI origin;
        private final Path folder;
        private final String question;
        private final AtomicInteger providerCalls = new AtomicInteger();
        private final AtomicInteger searches = new AtomicInteger();
        private final AtomicInteger focusedSearches = new AtomicInteger();
        private final AtomicInteger graphReads = new AtomicInteger();
        private final AtomicInteger exactReads = new AtomicInteger();
        private final AtomicInteger policies = new AtomicInteger();
        private final AtomicInteger changedPolicyAt = new AtomicInteger(Integer.MAX_VALUE);
        private final AtomicInteger graphStatus = new AtomicInteger(200);
        private final AtomicInteger companionStatus = new AtomicInteger(200);
        private final AtomicReference<JsonNode> providerBody = new AtomicReference<>();
        private final AtomicReference<String> finishReason = new AtomicReference<>("tool_calls");
        private final AtomicReference<List<String>> lastExactReferences = new AtomicReference<>();
        private volatile boolean threeHopGraph;
        private volatile boolean handoffAlternates;
        private volatile boolean focusedRecall;
        private volatile boolean focusedPath = true;

        private Fixture(Path folder) throws Exception {
            this(folder, QUESTION, 384);
        }

        private Fixture(Path folder, String question, int approvedCap) throws Exception {
            this.folder = folder;
            this.question = question;
            var tools = AssistantReadTools.naturalDefinitions(ALLOWED);
            var payload = ModelDispatchApproval.payload(AssistantModelRouter.toolPayloadBinding(Long.toString(RELEASE), approvedCap),
                    ReferenceAssistant.prompt(AssistantReadTools.MULTIPLE_PROMPT), question, tools);
            var grant = new ModelDispatchApproval.Grant("controlled-agent", AssistantModelRouter.Provider.OPENAI,
                    AssistantModelRouter.Task.TOOL_SELECTION, MODEL, "global", "fixture-approval",
                    ModelDispatchApproval.credentialSha256(PROVIDER_FIXTURE_KEY), NOW.plusSeconds(120), Set.of(payload.sha256()),
                    1, 1, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE);
            Files.write(folder.resolve("approval"), JSON.writeValueAsBytes(new ModelDispatchApproval.Policy(List.of(grant))));
            Files.createFile(folder.resolve("ledger"));
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            server.createContext("/v1/chat/completions", this::model);
            server.createContext("/api/v2/knowledge/reference/releases/81/memberships/verify", this::policy);
            server.createContext("/api/v2/search/reference/releases/81/knowledge", this::search);
            server.createContext("/api/v2/knowledge/reference/releases/81/answer-evidence", this::exact);
            server.createContext("/api/v2/graph/reference/releases/81/path", this::graph);
            server.start();
        }

        private AssistantModelRouter router() {
            return router(SpringAssistantModel.TOOL_OUTPUT_TOKENS);
        }

        private AssistantModelRouter router(int tokens) {
            return new AssistantModelRouter(Map.of("OPENAI_API_KEY", PROVIDER_FIXTURE_KEY,
                    "BIZATLAS_V2_AI_EXTERNAL_ENABLED", "true", "BIZATLAS_V2_AI_OPENAI_MODEL", MODEL,
                    "BIZATLAS_V2_AI_TOOL_MAX_OUTPUT_TOKENS", Integer.toString(tokens),
                    "BIZATLAS_V2_AI_APPROVAL_FILE", folder.resolve("approval").toString(),
                    "BIZATLAS_V2_AI_LEDGER_FILE", folder.resolve("ledger").toString()),
                    Clock.fixed(NOW, ZoneOffset.UTC), origin, origin.resolve("/v1"));
        }

        private AssistantReadTools.ReadOrigins origins() {
            return new AssistantReadTools.ReadOrigins(origin, origin, origin);
        }

        private void model(HttpExchange exchange) throws IOException {
            try (exchange) {
                providerCalls.incrementAndGet();
                assertEquals("Bearer " + PROVIDER_FIXTURE_KEY, exchange.getRequestHeaders().getFirst("Authorization"));
                assertEquals(1, Files.readAllLines(folder.resolve("ledger")).size());
                providerBody.set(JSON.readTree(exchange.getRequestBody()));
                var response = JSON.readTree("""
                        {"id":"fixture-job","object":"chat.completion","created":1,"model":"fixture-model",
                         "choices":[{"index":0,"message":{"role":"assistant","content":null,"tool_calls":[
                           {"id":"1","type":"function","function":{"name":"search_reference_knowledge","arguments":"{}"}},
                           {"id":"2","type":"function","function":{"name":"read_reference_version","arguments":"{}"}},
                           {"id":"3","type":"function","function":{"name":"read_reference_path","arguments":"{}"}}
                         ]},"finish_reason":"%s"}],
                         "usage":{"prompt_tokens":51,"completion_tokens":14,"total_tokens":65}}
                        """.formatted(finishReason.get()));
                send(exchange, 200, response);
            }
        }

        private void policy(HttpExchange exchange) throws IOException {
            try (exchange) {
                assertReader(exchange);
                var references = JSON.readTree(exchange.getRequestBody()).path("references");
                assertTrue(references.isArray());
                long epoch = policies.incrementAndGet() >= changedPolicyAt.get() ? 2 : 1;
                var members = references.valueStream().map(JsonNode::asString).filter(ROOT::equals).map(Fixture::ref).toList();
                send(exchange, 200, Map.of("sequence", RELEASE, "policyEpoch", epoch, "members", members));
            }
        }

        private void search(HttpExchange exchange) throws IOException {
            try (exchange) {
                assertReader(exchange);
                int limit = ConversationGraph.handoffRequested(question) ? 8 : 4;
                String query = URLDecoder.decode(exchange.getRequestURI().getRawQuery(), StandardCharsets.UTF_8);
                String original = "limit=" + limit + "&q=" + question + "&lexicalOnly=true";
                if (!query.equals(original)) {
                    assertTrue(query.startsWith("limit=8&q=APS MES ") && query.endsWith("&lexicalOnly=true"));
                    focusedSearches.incrementAndGet();
                    List<String> found = !focusedRecall ? List.of() : query.contains("工序回执") ? List.of(FOCUSED_TECHNIQUE)
                            : List.of(FOCUSED_SCENARIO, "ux.example.dispatch.handoff@1", FOCUSED_ACTION, FOCUSED_RULE);
                    send(exchange, 200, Map.of("sequence", RELEASE, "references", found.stream().map(Fixture::ref).toList()));
                    return;
                }
                searches.incrementAndGet();
                var references = new ArrayList<>(List.of(ref(ROOT), ref(MISSING), ref(TARGET)));
                if (focusedRecall) references.add(ref(FOCUSED_TOPIC));
                if (handoffAlternates) references.addAll(List.of(ref("cap.example.unrelated@1"), ref(TECHNIQUE),
                        ref("cap.example.extra-6@1"), ref("cap.example.extra-7@1"), ref("cap.example.extra-8@1")));
                send(exchange, 200, Map.of("sequence", RELEASE, "references", references));
            }
        }

        private void exact(HttpExchange exchange) throws IOException {
            try (exchange) {
                assertReader(exchange);
                exactReads.incrementAndGet();
                var requested = JSON.readTree(exchange.getRequestBody()).path("references").valueStream()
                        .map(JsonNode::asString).toList();
                lastExactReferences.set(requested);
                if (requested.contains(TARGET) && companionStatus.get() != 200) {
                    send(exchange, companionStatus.get(), Map.of());
                    return;
                }
                send(exchange, 200, Map.of("sequence", RELEASE, "evidence", requested.stream().map(Fixture::answerEvidence).toList()));
            }
        }

        private static Map<String, Object> answerEvidence(String exact) {
            var excerpt = switch (exact) {
                case ROOT -> "仅使用已确认资源。";
                case TARGET -> "排程回执必须使用原计划版本。";
                case PLAN -> "已开工工序继续使用原有效排程，未开工范围按有效版本处理。";
                case WORK -> "仓库温湿度由仓储岗位逐日登记。";
                case TECHNIQUE -> "MES按计划版本逐工序回传执行状态；拒绝时仍保留原有效排程。";
                case FOCUSED_RULE -> "MES拒绝时仍保留原计划版本及其派工范围。";
                case FOCUSED_ACTION -> "APS下发排程要核对原计划版本和工序范围。已开工工序由现场负责人确认后处置。";
                case FOCUSED_TECHNIQUE -> "MES接收计划版本后按工序范围回传。逐工序保存执行状态、回执和原键。";
                case FOCUSED_SCENARIO -> "APS发布后由MES确认接收范围及回执。";
                case CouponRefundTrial.REFERENCE -> "按每行净额占比拆分订单券。试算退款基数取原成交行。";
                default -> throw new AssertionError("未登记的精确知识");
            };
            return Map.of("reference", ref(exact), "title", "运行校验", "excerpt", excerpt,
                    "truncated", false, "inputSha256", "a".repeat(64), "answerPointExclusions", List.of());
        }

        private void graph(HttpExchange exchange) throws IOException {
            try (exchange) {
                assertReader(exchange);
                graphReads.incrementAndGet();
                if (graphStatus.get() != 200) {
                    send(exchange, graphStatus.get(), Map.of());
                    return;
                }
                String query = exchange.getRequestURI().getQuery();
                boolean priority = focusedPath && query.equals("root=" + FOCUSED_RULE + "&target=" + FOCUSED_ACTION);
                if (!priority && !query.equals("root=" + ROOT + "&target=" + TARGET)) {
                    send(exchange, 404, Map.of());
                    return;
                }
                var path = priority ? List.of(FOCUSED_RULE, FOCUSED_ACTION)
                        : threeHopGraph ? List.of(ROOT, PLAN, WORK, TARGET) : List.of(ROOT, TARGET);
                var nodes = path.stream().map(ref -> Map.of("ref", ref, "title", "流程节点")).toList();
                var edges = new ArrayList<Map<String, Object>>();
                for (int index = 1; index < path.size(); index++) {
                    edges.add(Map.of("ref", "rel.example.link-" + index + "@1", "source", path.get(index - 1),
                            "target", path.get(index), "type", priority ? "GOVERNS" : "RELATED_TO", "conditions", Map.of("planState", List.of("PUBLISHED"))));
                }
                send(exchange, 200, Map.of("sequence", RELEASE, "graphSha256", "b".repeat(64), "paths",
                        List.of(Map.of("nodes", nodes, "edges", edges))));
            }
        }

        private static Map<String, Object> ref(String exact) {
            return Map.of("sequence", RELEASE, "knowledgeId", exact.substring(0, exact.lastIndexOf('@')), "version", 1);
        }

        private static void assertReader(HttpExchange exchange) {
            assertEquals("Bearer " + LOCAL_TOKEN, exchange.getRequestHeaders().getFirst("Authorization"));
        }

        private static void send(HttpExchange exchange, int status, Object data) throws IOException {
            var body = JSON.writeValueAsBytes(data);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
