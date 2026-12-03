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
    void ranksOnlyUniquePositionsFromTheActualBatch() {
        var candidates = List.of("first", "second", "third");
        assertEquals(List.of("third", "first"),
                RerankProvider.ranking(json.readTree("{\"positions\":[3,1]}"), candidates, 2).orElseThrow());
        for (String rejected : List.of("{\"positions\":[2,2]}", "{\"positions\":[4,1]}", "{\"positions\":[1.5,1]}")) {
            assertTrue(RerankProvider.ranking(json.readTree(rejected), candidates, 2).isEmpty());
        }
    }

    @Test
    void onlyReturnsAnswerPointsWithExactSupportFromSelectedEvidence() {
        var source = json.readTree("""
                {"reference":{"knowledgeId":"fixture.aps.capacity","version":1,"sequence":81},
                 "excerpt":"仅纳入已确认的可用产能。按资源和班次分别核对计划负荷。"}
                """);
        var accepted = json.readTree("""
                [{"position":1,"text":"核算时采用已确认的可用产能。","quoteNumber":1}]
                """);
        var quotes = List.of(ReferenceAnswer.sourceQuotes(source));
        var point = ReferenceAnswer.verifiedPoints(accepted, List.of(1), List.of(source), quotes).getFirst();
        assertEquals(source.path("reference"), point.reference());
        assertEquals("仅纳入已确认的可用产能。", point.quote());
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
        assertEquals(AssistantReadTools.ReadTool.SEARCH, AssistantReadTools.verifiedChoice(List.of(query), allowed).tool());
        assertNull(AssistantReadTools.verifiedChoice(List.of(), allowed));
        assertThrows(ValidationException.class, () -> AssistantReadTools.verifiedChoice(List.of(query, query), allowed));
        assertThrows(ValidationException.class, () -> AssistantReadTools.verifiedChoice(List.of(query), List.of()));
        var duplicate = new AssistantMessage.ToolCall("one", "function", query.name(), "{\"query\":\"库存\",\"query\":\"草稿\"}");
        assertThrows(JacksonException.class, () -> AssistantReadTools.verifiedChoice(List.of(duplicate), allowed));
        assertFalse(AssistantReadTools.ReadTool.PROJECT.authorized(List.of("SCOPE_assistant.tools.read")));
    }

    @Test
    void estimatesCostsWithoutRoundingAwaySmallCalls() {
        var billing = new DeepSeekAssistantModel.Billing(new BigDecimal("0.3"), new BigDecimal("1.2"));
        assertEquals(new BigDecimal("0.0000570"), billing.estimate(170, 5));
    }

    @Test
    void recordsBillableUsageBeforeRejectingInvalidModelContent() {
        var recorded = new ArrayList<LocalIntentModel.Usage>();
        var model = new DeepSeekAssistantModel(prompt -> new ChatResponse(List.of(new Generation(new AssistantMessage("bad"))),
                ChatResponseMetadata.builder().usage(new DefaultUsage(170, 5)).build()), json,
                new DeepSeekAssistantModel.Billing(new BigDecimal("0.3"), new BigDecimal("1.2")),
                "deepseek-flash", false, recorded::add);
        assertThrows(SystemException.class, () -> model.structured("fixture", "fixture", null));
        assertEquals(5, recorded.getFirst().outputTokens());
        assertEquals(1, recorded.size());
    }

    private static Jwt caller(String scope) {
        var now = Instant.now();
        return Jwt.withTokenValue("fixture").header("alg", "RS256").subject("reader")
                .issuedAt(now).expiresAt(now.plusSeconds(60)).claim("scope", scope).build();
    }
}
