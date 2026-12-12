package bizatlas.v2.assistant;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** D25 的试算只取当前题面，使用同一精确规则版本的两条已读依据。 */
class InvoiceRemainingTrialTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String KNOWLEDGE_ID = "rule.erp.invoice-receipt-remaining";
    private static final String READ_SCOPE = "knowledge.membership.read knowledge.assistant.context";
    private static final Jwt CALCULATOR = caller(READ_SCOPE + " assistant.calculate");
    private static final Jwt EXTERNAL_MODEL = caller("assistant.model.external");
    private static final List<String> SCOPES = AssistantReadTools.scopes(CALCULATOR);
    private static final String D25 = "采购有效入库 36 件，前一张发票已匹配 21 件。新发票数量 18 件，净价相同。应付如何判断？";
    private static final String INDEPENDENT = "同一采购行有效收货52件，前一张发票已生效匹配34件，本次发票数量22件，"
            + "净价与采购一致。应付如何处理？";

    @Test
    void reproducesFrozenCaseAndKeepsTheTwoGatesSeparate() {
        var points = points();
        var trial = ScenarioTrial.derive(D25, SCOPES, points);

        assertNotNull(trial);
        assertEquals(ScenarioTrial.Kind.INVOICE_REMAINING, trial.kind());
        assertEquals(points.get(0).path("reference"), trial.reference());
        assertTrue(trial.lines().getFirst().contains("36 − 21 = 15 件"));
        assertTrue(trial.lines().getLast().contains("超出可匹配数量 3 件"));
        assertTrue(trial.lines().getLast().contains("即使题设净价相同，也不能通过数量校验"));
        assertTrue(trial.conditionsToConfirm().getFirst().contains("同一采购行且单位一致"));
        assertTrue(trial.conditionsToConfirm().getFirst().contains("已生效匹配"));
        assertTrue(trial.conditionsToConfirm().getFirst().contains("无其他占用或冲回"));
        assertTrue(trial.conditionsToConfirm().contains("建议保留原采购单、收货凭证、发票、既有匹配记录和数量差异，交有权限的责任岗复核。"));
        assertTrue(trial.conditionsToConfirm().getLast().contains("尚未核实实际审批、匹配或应付过账状态"));
        assertStaysLocal(D25);
    }

    @Test
    void independentVariantUsesItsOwnQuantities() {
        var trial = ScenarioTrial.derive(INDEPENDENT, SCOPES, points());

        assertNotNull(trial);
        assertTrue(trial.lines().getFirst().contains("52 − 34 = 18 件"));
        assertTrue(trial.lines().getLast().contains("超出可匹配数量 4 件"));
        assertStaysLocal(INDEPENDENT);
    }

    @Test
    void reportsWithinLimitAndExhaustedBalanceWithoutConfirmingActualMatching() {
        var points = points();
        var within = ScenarioTrial.derive(INDEPENDENT.replace("22件", "17件"), SCOPES, points);
        var equal = ScenarioTrial.derive(INDEPENDENT.replace("22件", "18件"), SCOPES, points);
        var exhausted = ScenarioTrial.derive(INDEPENDENT.replace("34件", "52件"), SCOPES, points);

        assertNotNull(within);
        assertTrue(within.lines().getLast().contains("未超出可匹配数量，试算后余额为 1 件"));
        assertTrue(within.conditionsToConfirm().getLast().contains("尚未核实实际审批、匹配或应付过账状态"));
        assertNotNull(equal);
        assertTrue(equal.lines().getLast().contains("未超出可匹配数量，试算后余额为 0 件"));
        assertNotNull(exhausted);
        assertTrue(exhausted.lines().getFirst().contains("52 − 52 = 0 件"));
        assertTrue(exhausted.lines().getLast().contains("超出可匹配数量 22 件"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "采购有效入库三箱，前一张发票已匹配一箱，新发票数量两箱，净价相同。应付如何判断？",
            "采购有效入库三十六件，前一张发票已匹配二十一件。新发票数量十八件或十九件，净价相同。应付如何判断？",
            "采购有效入库 36 件，前一张发票已匹配 2 1 件。新发票数量 18 件，净价相同。应付如何判断？",
            "采购有效入库 36 件，前一张发票已匹配 37 件。新发票数量 18 件，净价相同。应付如何判断？",
            "采购有效入库 36 件，前一张发票已匹配 21 件。新发票数量 0 件，净价相同。应付如何判断？",
            "采购有效入库 36 件，另一采购单的发票已匹配 21 件。新发票数量 18 件，净价相同。应付如何判断？",
            "采购有效入库 36 件，前一张发票已匹配 21 件。新发票数量 18 箱，净价相同。应付如何判断？",
            "采购有效入库 36 件，前一张发票已匹配 21 件，其中 2 件已冲回。新发票数量 18 件，净价相同。应付如何判断？",
            "采购有效入库 36 件，前一张发票已匹配 21 件。新发票数量 18 件，净价未知。应付如何判断？"
    })
    void refusesUnsupportedOrConflictingInputsAndKeepsTheNumbersLocal(String question) {
        assertNull(ScenarioTrial.derive(question, SCOPES, points()), question);
        assertStaysLocal(question);
    }

    @Test
    void requiresAllScopesAndTwoPointsFromTheSameExactRule() {
        for (String missing : SCOPES) {
            assertNull(ScenarioTrial.derive(D25, SCOPES.stream().filter(scope -> !scope.equals(missing)).toList(), points()), missing);
        }
        assertNull(ScenarioTrial.derive(D25, SCOPES, JSON.createArrayNode()));

        var mismatched = points();
        ((ObjectNode) mismatched.get(1).path("reference")).put("version", 2);
        assertNull(ScenarioTrial.derive(D25, SCOPES, mismatched));

        var otherRule = points();
        otherRule.forEach(point -> ((ObjectNode) point.path("reference")).put("knowledgeId", "rule.other"));
        assertNull(ScenarioTrial.derive(D25, SCOPES, otherRule));
    }

    @Test
    void replayRecomputesFromTheCurrentQuestionAndCurrentPermissions() throws InterruptedException {
        var points = points();
        var receipt = ScenarioTrial.derive(D25, SCOPES, points);
        assertNotNull(receipt);
        var answer = JSON.createObjectNode().put("sequence", 83);
        answer.set("points", points);
        answer.putArray("evidence").addObject().set("reference", receipt.reference().deepCopy());
        answer.putObject("businessTools").set("scenarioTrial", JSON.valueToTree(receipt));

        assertSame(answer, ConversationBusinessTools.replay(answer, CALCULATOR, null, D25));
        assertFalse(ConversationBusinessTools.replay(answer, caller(READ_SCOPE), null, D25)
                .path("businessTools").has("scenarioTrial"));
        assertFalse(ConversationBusinessTools.replay(answer, CALCULATOR, null, D25.replace("18 件", "16 件"))
                .path("businessTools").has("scenarioTrial"));
        assertTrue(answer.path("businessTools").has("scenarioTrial"));
    }

    @Test
    void keepsConceptualInvoiceQuestionsEligibleForAuthorizedExternalUse() {
        String question = "采购收货和发票如何匹配，净价规则如何设计？";
        assertFalse(ConversationBusinessTools.usesLocalInputs(question));
        assertTrue(AssistantModel.maySendQuestion(EXTERNAL_MODEL, question));
    }

    @Test
    void keepsBothApplicableInvoiceRulesUnderTheSharedPointLimit() {
        var sources = new ArrayList<JsonNode>();
        String gate = "按可匹配收货余额和净价容差两条证据判断能否完成。";
        String balance = "可匹配数量等于有效收货量减去已生效匹配量。";
        var rule = fixture(KNOWLEDGE_ID, gate + " 有可关联实物采购、同单位发票和同货币有效收货。 "
                + balance + "同口径净价差率为（发票净单价减采购净单价）的绝对值除以采购净单价。");
        for (int i = 1; i <= 3; i++) {
            sources.add(fixture("fn.erp.other-" + i, "同一采购行的来源凭证" + i + "。有效收货核查" + i
                    + "。前一张发票已生效匹配的净价核查" + i + "。发票数量差异" + i + "。"));
        }
        sources.add(rule);
        var points = ReferenceBusinessAnswer.localQuestionPoints(sources, INDEPENDENT, false);
        assertEquals(10, points.size());
        assertNotNull(ScenarioTrial.derive(INDEPENDENT, SCOPES, JSON.valueToTree(points)));
        rule.putArray("answerPointExclusions").addObject().put("startCodePoint", 0).put("endCodePoint", gate.length());
        var restricted = ReferenceBusinessAnswer.localQuestionPoints(sources, INDEPENDENT, false);
        assertFalse(restricted.stream().anyMatch(point -> gate.equals(point.text())));
        assertNull(ScenarioTrial.derive(INDEPENDENT, SCOPES, JSON.valueToTree(restricted)));
    }

    private static ObjectNode fixture(String id, String excerpt) {
        var source = JSON.createObjectNode().put("title", "采购行发票数量核对").put("excerpt", excerpt)
                .put("inputSha256", "a".repeat(64));
        source.putArray("answerPointExclusions");
        source.putObject("reference").put("sequence", 83).put("knowledgeId", id).put("version", 1);
        return source;
    }

    private static void assertStaysLocal(String question) {
        assertTrue(ConversationBusinessTools.usesLocalInputs(question), question);
        assertFalse(AssistantModel.maySendQuestion(EXTERNAL_MODEL, question), question);
    }

    private static Jwt caller(String scope) {
        return Jwt.withTokenValue("local").header("alg", "RS256").claim("scope", scope).build();
    }

    private static ArrayNode points() {
        var points = JSON.createArrayNode();
        addPoint(points, "按可匹配收货余额和净价容差两条证据判断能否完成。", 0);
        addPoint(points, "可匹配数量等于有效收货量减去已生效匹配量。", 68);
        return points;
    }

    private static void addPoint(ArrayNode points, String quote, int start) {
        var point = points.addObject().put("text", quote).put("quote", quote);
        point.putObject("reference").put("sequence", 83).put("knowledgeId", KNOWLEDGE_ID).put("version", 1);
        point.putObject("sourceLocation").put("startCodePoint", start).put("endCodePoint", start + quote.length());
    }
}
