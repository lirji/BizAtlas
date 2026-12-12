package bizatlas.v2.assistant;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import bizatlas.contract.error.ValidationException;
import bizatlas.contract.error.SystemException;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 保护模型授权、索引映射和任意工具请求这些外部输入边界。 */
class ModelBoundariesTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void requiresAnExplicitExternalScope() {
        assertFalse(AssistantModel.mayUseExternal(caller("assistant.explain")));
        assertTrue(AssistantModel.mayUseExternal(caller("assistant.explain assistant.model.external")));
    }

    @Test
    void excludesPrivateToolInputsEvenForAuthorizedModelCallers() {
        var authorized = caller("assistant.explain assistant.model.external");
        assertTrue(AssistantModel.maySendQuestion(authorized, "说明排产审批有哪些业务边界"));
        assertFalse(AssistantModel.maySendQuestion(authorized, "检查项目 12345678-1234-1234-1234-123456789abc 的修订 3"));
        assertFalse(AssistantModel.maySendQuestion(authorized, "用公式“实际负荷”检查计划"));
        assertFalse(AssistantModel.maySendQuestion(authorized, "用 required=15.5 复算"));
        assertFalse(AssistantModel.maySendQuestion(caller("assistant.explain"), "说明排产审批有哪些业务边界"));
    }

    @Test
    void replayHidesStoredFormulaWithoutBothCurrentScopesAndPreservesOtherEvidence() throws Exception {
        var stored = json.readTree("""
                {"sequence":81,"status":"REFERENCES",
                 "evidence":[{"reference":{"knowledgeId":"fixture.aps.capacity","version":1,"sequence":81}}],
                 "businessTools":{"project":{"status":"NEEDS_INPUT"},
                                  "formula":{"status":"VERIFIED","exactValue":"14",
                                             "receipt":{"reference":{"knowledgeId":"fixture.aps.capacity","version":1,
                                                                     "sequence":81},"label":"复核合计",
                                                        "calculation":{"expression":"7 × 2"}}}}}
                """);
        for (String grant : List.of("knowledge.membership.read", "assistant.calculate")) {
            // 缺少任一用途时不应访问权威公式入口，令回放无法使用 HTTP 客户端。
            var disclosed = ConversationBusinessTools.replay(stored, caller("assistant.history.read " + grant), null);
            assertEquals(json.readTree("""
                    {"status":"UNAVAILABLE"}
                    """), disclosed.path("businessTools").path("formula"));
            assertEquals(stored.path("evidence"), disclosed.path("evidence"));
            assertEquals(stored.path("businessTools").path("project"), disclosed.path("businessTools").path("project"));
        }
        assertEquals("14", stored.path("businessTools").path("formula").path("exactValue").asText());
    }

    @Test
    void onlyReturnsAnswerPointsWithExactSupportFromSelectedEvidence() {
        var source = json.readTree("""
                {"reference":{"knowledgeId":"fixture.aps.capacity","version":1,"sequence":81},
                 "excerpt":"仅纳入已确认的可用产能。按资源和班次分别核对计划负荷。","answerPointExclusions":[]}
                """);
        var accepted = json.readTree("""
                [{"position":1,"text":"核算时采用已确认的可用产能。","quoteNumber":1}]
                """);
        var quotes = List.of(ReferenceBusinessAnswer.sourceQuotes(source));
        var point = ReferenceAnswer.verifiedPoints(accepted, List.of(1), List.of(source), quotes).getFirst();
        assertEquals(source.path("reference"), point.reference());
        assertEquals("仅纳入已确认的可用产能。", point.quote());
        assertEquals(point.quote(), point.text());
        assertTrue(ReferenceAnswer.verifiedPoints(accepted, List.of(), List.of(source), quotes).isEmpty());
        assertTrue(ReferenceAnswer.verifiedPoints(json.readTree(accepted.toString().replace("\"quoteNumber\":1", "\"quoteNumber\":3")),
                List.of(1), List.of(source), quotes).isEmpty());
        assertTrue(ReferenceAnswer.verifiedPoints(json.readTree("[" + accepted.get(0) + "," + accepted.get(0) + "]"),
                List.of(1), List.of(source), quotes).isEmpty());
    }

    @Test
    void neverExecutesMultipleOrUnregisteredToolsAndRejectsDuplicateInput() {
        var allowed = List.of(AssistantReadTools.ReadTool.SEARCH);
        var query = new AssistantMessage.ToolCall("one", "function", "search_reference_knowledge", "{\"query\":\"库存\"}");
        assertEquals(AssistantReadTools.ReadTool.SEARCH, AssistantReadTools.verifiedChoice(81, List.of(query), allowed).tool());
        assertNull(AssistantReadTools.verifiedChoice(81, List.of(), allowed));
        assertThrows(ValidationException.class, () -> AssistantReadTools.verifiedChoice(81, List.of(query, query), allowed));
        assertThrows(ValidationException.class, () -> AssistantReadTools.verifiedChoice(81, List.of(query), List.of()));
        var wrongKind = new AssistantMessage.ToolCall("one", "custom", query.name(), query.arguments());
        assertThrows(ValidationException.class, () -> AssistantReadTools.verifiedChoice(81, List.of(wrongKind), allowed));
        var duplicate = new AssistantMessage.ToolCall("one", "function", query.name(), "{\"query\":\"库存\",\"query\":\"草稿\"}");
        assertThrows(JacksonException.class, () -> AssistantReadTools.verifiedChoice(81, List.of(duplicate), allowed));
        assertFalse(AssistantReadTools.ReadTool.PROJECT.authorized(List.of("SCOPE_assistant.tools.read")));
    }

    @Test
    void partialEvidenceRetainsSuccessfulToolsAndNeverMasksPermissionErrors() throws Exception {
        var search = new AssistantReadTools.Choice(AssistantReadTools.ReadTool.SEARCH, json.createObjectNode());
        var graph = new AssistantReadTools.Choice(AssistantReadTools.ReadTool.GRAPH, json.createObjectNode());
        var formula = new AssistantReadTools.Choice(AssistantReadTools.ReadTool.FORMULA, json.createObjectNode());
        var choices = List.of(search, graph, formula);
        var partial = AssistantReadTools.executeBatch(81, choices, true, choice -> switch (choice.tool()) {
            case SEARCH -> List.of("metric.aps.capacity@1");
            case GRAPH -> throw new GraphReference.EvidenceUnavailable(404, "internal detail");
            default -> throw new java.net.http.HttpTimeoutException("internal address");
        });
        assertEquals(AssistantReadTools.Status.PARTIAL_EVIDENCE, partial.status());
        assertEquals(1, partial.results().size());
        assertEquals(List.of(AssistantReadTools.Omission.MISSING, AssistantReadTools.Omission.UNAVAILABLE),
                partial.omissions().stream().map(AssistantReadTools.ToolOmission::code).toList());
        assertFalse(json.writeValueAsString(partial).contains("internal"));

        assertThrows(ReferenceAnswer.EvidenceUnavailable.class, () -> AssistantReadTools.executeBatch(81, choices, true, choice -> {
            if (choice == search) return List.of("metric.aps.capacity@1");
            throw new ReferenceAnswer.EvidenceUnavailable(403);
        }));
        assertThrows(GraphReference.EvidenceUnavailable.class, () -> AssistantReadTools.executeBatch(81, choices, false, choice -> {
            if (choice == search) return List.of("metric.aps.capacity@1");
            throw new GraphReference.EvidenceUnavailable(404, "unavailable");
        }));
        assertThrows(ReferenceAnswer.EvidenceUnavailable.class, () -> AssistantReadTools.executeBatch(81, choices, true,
                choice -> { throw new ReferenceAnswer.EvidenceUnavailable(503); }));
    }

    @Test
    void acceptsAControlledSpringAiToolPlanAndRejectsTheEntireInvalidSelection() {
        var search = new AssistantMessage.ToolCall("1", "function", "search_reference_knowledge", "{\"query\":\"库存\"}");
        var graph = new AssistantMessage.ToolCall("2", "function", "read_reference_path",
                "{\"root\":\"cap.plm.engineering-change@1\",\"target\":\"scn.p2m.bom-route@1\"}");
        var formula = new AssistantMessage.ToolCall("3", "function", "calculate_reference_formula",
                "{\"knowledgeId\":\"metric.aps.capacity\",\"version\":1,\"label\":\"负荷\",\"facts\":{\"required\":5,\"available\":8}}");
        var project = new AssistantMessage.ToolCall("4", "function", "read_project_revision",
                "{\"key\":\"12345678-1234-1234-1234-123456789abc\",\"revision\":2}");
        var plan = List.of(search, graph, formula);
        var assistant = AssistantMessage.builder().content("").toolCalls(plan).build();
        var model = new SpringAssistantModel(prompt -> new ChatResponse(List.of(new Generation(assistant))), json,
                AssistantModelRouter.Provider.DEEPSEEK, null, "deepseek-flash", false, usage -> {}, definitions -> DeepSeekAssistantModel.tools(definitions, SpringAssistantModel.TOOL_OUTPUT_TOKENS));
        var returned = model.tools("fixture", "fixture", List.of());
        var allowed = List.of(AssistantReadTools.ReadTool.values());
        assertEquals(List.of(AssistantReadTools.ReadTool.SEARCH, AssistantReadTools.ReadTool.GRAPH, AssistantReadTools.ReadTool.FORMULA),
                AssistantReadTools.verifiedChoices(81, returned, allowed).stream().map(AssistantReadTools.Choice::tool).toList());
        assertEquals(AssistantReadTools.ReadTool.PROJECT, AssistantReadTools.verifiedChoices(81, List.of(project), allowed).getFirst().tool());
        assertThrows(ValidationException.class, () -> AssistantReadTools.verifiedChoices(81, List.of(search, graph, formula, project), allowed));
        assertThrows(ValidationException.class, () -> AssistantReadTools.verifiedChoices(81, List.of(search, search), allowed));
        assertThrows(ValidationException.class, () -> AssistantReadTools.verifiedChoices(81, List.of(search, project),
                List.of(AssistantReadTools.ReadTool.SEARCH)));
        var invalid = new AssistantMessage.ToolCall("4", "function", project.name(),
                "{\"key\":\"12345678-1234-1234-1234-123456789abc\",\"revision\":\"2\"}");
        assertThrows(ValidationException.class, () -> AssistantReadTools.verifiedChoices(81, List.of(search, invalid), allowed));
    }

    @Test
    void verifiesExactToolArgumentsBeforeAnyToolMayReadEvidence() {
        var allowed = List.of(AssistantReadTools.ReadTool.values());
        var search = new AssistantMessage.ToolCall("1", "function", "search_reference_knowledge", """
                {"query":"库存"}
                """);
        var invalidGraph = new AssistantMessage.ToolCall("2", "function", "read_reference_path", """
                {"root":"cap.plm.change@1","target":"未提供精确版本"}
                """);
        var invalidProject = new AssistantMessage.ToolCall("3", "function", "read_project_revision", """
                {"key":"12345678-1234-1234-1234-123456789abc","revision":2147483648}
                """);
        var invalidFormula = new AssistantMessage.ToolCall("4", "function", "calculate_reference_formula", """
                {"knowledgeId":"metric.aps.capacity","version":1,"label":"负荷","facts":[5,8]}
                """);
        for (var invalid : List.of(invalidGraph, invalidProject, invalidFormula)) {
            assertThrows(ValidationException.class,
                    () -> AssistantReadTools.verifiedChoices(81, List.of(search, invalid), allowed));
            assertThrows(ValidationException.class, () -> AssistantReadTools.verifiedChoice(81, List.of(invalid), allowed));
        }
    }

    @Test
    void estimatesCostsWithoutRoundingAwaySmallCalls() {
        var billing = new SpringAssistantModel.Billing(new BigDecimal("0.3"), new BigDecimal("1.2"));
        assertEquals(new BigDecimal("0.0000570"), billing.estimate(170, 5));
    }

    @Test
    void recordsBillableUsageBeforeRejectingInvalidModelContent() {
        var recorded = new ArrayList<AssistantModel.Usage>();
        var model = new SpringAssistantModel(prompt -> new ChatResponse(List.of(new Generation(new AssistantMessage("bad"))),
                ChatResponseMetadata.builder().usage(new DefaultUsage(170, 5)).build()), json,
                AssistantModelRouter.Provider.DEEPSEEK, new SpringAssistantModel.Billing(new BigDecimal("0.3"), new BigDecimal("1.2")),
                "deepseek-flash", false, recorded::add, definitions -> DeepSeekAssistantModel.tools(definitions, SpringAssistantModel.TOOL_OUTPUT_TOKENS));
        assertEquals(ModelErrorCode.STRUCTURED_OUTPUT_INVALID,
                assertThrows(SystemException.class, () -> model.structured("fixture", "fixture", null)).error());
        assertEquals(5, recorded.getFirst().outputTokens());
        assertEquals(1, recorded.size());
    }

    @Test
    void recordsUsageAndRejectsOtherwiseValidOutputsWhenTheProviderTruncatesOrFiltersThem() {
        for (String outcome : List.of("length", "content_filter")) {
            var recorded = new ArrayList<AssistantModel.Usage>();
            var response = new ChatResponse(List.of(new Generation(new AssistantMessage("{\"positions\":[]}"),
                    ChatGenerationMetadata.builder().finishReason(outcome).build())),
                    ChatResponseMetadata.builder().usage(new DefaultUsage(25, 8)).build());
            var model = new SpringAssistantModel(prompt -> response, json, AssistantModelRouter.Provider.OPENAI, null,
                    "fixture", false, recorded::add, definitions -> DeepSeekAssistantModel.tools(definitions, SpringAssistantModel.TOOL_OUTPUT_TOKENS));
            var reason = outcome.equals("length") ? ModelErrorCode.RESPONSE_LIMIT_EXCEEDED : ModelErrorCode.STRUCTURED_OUTPUT_INVALID;
            assertEquals(reason, assertThrows(SystemException.class, () -> model.structured("fixture", "fixture", null)).error());
            assertEquals(1, recorded.size());
            assertEquals(8, recorded.getFirst().outputTokens());
        }
    }

    private static Jwt caller(String scope) {
        var now = Instant.now();
        return Jwt.withTokenValue("fixture").header("alg", "RS256").subject("reader")
                .issuedAt(now).expiresAt(now.plusSeconds(60)).claim("scope", scope).build();
    }
}
