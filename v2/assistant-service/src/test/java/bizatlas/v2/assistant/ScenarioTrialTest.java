package bizatlas.v2.assistant;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.*;

class ScenarioTrialTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> SCOPES = List.of("SCOPE_assistant.calculate", "SCOPE_knowledge.membership.read",
            "SCOPE_knowledge.assistant.context");
    private static final String CAMPAIGN = "两组各随机抽取 120 人。实验组净 21 单，对照组净 15 单。每新增一单毛贡献 4.50 元，额外投入 30 元。请试算";
    private static final String BATCH = "本批有9件不合格品返工，复检7件通过、2件报废待审，仓库最多可放行多少件？";

    @Test
    void usesOnlyGivenCountsAndUnroundedDifferences() {
        var points = points(true);
        var result = ScenarioTrial.derive(CAMPAIGN, SCOPES, points);
        assertTrue(result.lines().getFirst().contains("17.5%"));
        assertTrue(result.lines().getFirst().contains("12.5%"));
        assertTrue(result.lines().get(1).contains("5 个百分点"));
        assertTrue(result.lines().getLast().contains("= -3.00 元"));
        assertTrue(result.conditionsToConfirm().getLast().contains("显著性"));
        assertTrue(ScenarioTrial.derive(CAMPAIGN.replace("21 单", "14 单"), SCOPES, points)
                .lines().getLast().contains("= -34.50 元"));
        assertTrue(ScenarioTrial.derive(CAMPAIGN.replace("120", "123").replace("30 元", "10 元"), SCOPES, points)
                .lines().getLast().contains("= 17.00 元"));
        assertTrue(ScenarioTrial.derive(CAMPAIGN.replace("30 元", "27 元"), SCOPES, points)
                .lines().getLast().contains("= 0.00 元"));
    }

    @Test
    void rejectsInconsistentOrAmbiguousInputsAndStaysLocal() {
        for (String text : List.of(CAMPAIGN.replace("120", "0"), CAMPAIGN.replace("21", "121"),
                CAMPAIGN.replace("120", "1 20"), CAMPAIGN.replace("随机", "非随机"),
                CAMPAIGN + "，另有成本25元", CAMPAIGN.replace("4.50", "-4.50"))) {
            assertTrue(ConversationBusinessTools.usesLocalInputs(text));
            assertNull(ScenarioTrial.derive(text, SCOPES, points(true)));
        }
    }

    @Test
    void releaseIsConditionalAndCannotCrossLots() {
        var result = ScenarioTrial.derive(BATCH, SCOPES, points(false));
        assertTrue(result.lines().getFirst().contains("最多可释放 7 件"));
        assertTrue(result.lines().getLast().contains("2 件继续隔离"));
        assertTrue(result.conditionsToConfirm().getLast().contains("尚未核实"));
        for (String text : List.of(BATCH.replace("9件", "10件"), BATCH.replace("复检", "待复检"),
                BATCH.replace("2件", "另批2件"), BATCH.replace("通过", "通过但未签发"), BATCH.replace("件报废", "箱报废"))) {
            assertTrue(ConversationBusinessTools.usesLocalInputs(text));
            assertNull(ScenarioTrial.derive(text, SCOPES, points(false)));
        }
    }

    @Test
    void keepsQuantitativeVariantsLocalWithoutInterceptingConceptualQuestions() {
        var caller = Jwt.withTokenValue("local").header("alg", "RS256").claim("scope", "assistant.model.external").build();
        assertFalse(AssistantModel.maySendQuestion(caller, BATCH.replace("复检", "复验")));
        assertFalse(AssistantModel.maySendQuestion(caller, CAMPAIGN.replace("额外投入", "补贴")));
        assertTrue(AssistantModel.maySendQuestion(caller, "请解释对照组与毛贡献如何用于活动复盘"));
    }

    @Test
    void requiresBothPermissionsAndTheSameExactSource() {
        for (String scope : SCOPES) {
            var allowed = SCOPES.stream().filter(value -> !value.equals(scope)).toList();
            assertNull(ScenarioTrial.derive(BATCH, allowed, points(false)));
        }
        var mixed = points(true);
        ((ObjectNode) mixed.get(1).path("reference")).put("version", 2);
        assertNull(ScenarioTrial.derive(CAMPAIGN, SCOPES, mixed));
        assertNull(ScenarioTrial.derive(CAMPAIGN, SCOPES, points(false)));
        var missing = points(false);
        missing.remove(0);
        assertNull(ScenarioTrial.derive(BATCH, SCOPES, missing));
    }

    @Test
    void replaySuppressesTrialAfterScopeLossChangedQuestionOrExcludedEvidence() throws Exception {
        var points = points(false);
        var trial = ScenarioTrial.derive(BATCH, SCOPES, points);
        var answer = JSON.createObjectNode().put("sequence", 83);
        answer.set("points", points);
        answer.putArray("evidence").addObject().set("reference", trial.reference());
        answer.putObject("businessTools").set("scenarioTrial", JSON.valueToTree(trial));
        var full = Jwt.withTokenValue("local").header("alg", "RS256")
                .claim("scope", "assistant.calculate knowledge.membership.read knowledge.assistant.context").build();
        var reader = Jwt.withTokenValue("local").header("alg", "RS256")
                .claim("scope", "knowledge.membership.read knowledge.assistant.context").build();
        assertSame(answer, ConversationBusinessTools.replay(answer, full, null, BATCH));
        assertFalse(ConversationBusinessTools.replay(answer, reader, null, BATCH).path("businessTools").has("scenarioTrial"));
        assertFalse(ConversationBusinessTools.replay(answer, full, null, BATCH.replace("9件", "8件"))
                .path("businessTools").has("scenarioTrial"));
        points.remove(0);
        assertFalse(ConversationBusinessTools.replay(answer, full, null, BATCH).path("businessTools").has("scenarioTrial"));
        assertTrue(answer.path("businessTools").has("scenarioTrial"));
    }

    private ArrayNode points(boolean campaign) {
        var points = JSON.createArrayNode();
        var quotes = campaign ? List.of("用对照组和成熟实付估计净新增，用活动成本判断可否精算经营贡献。",
                "在固定相同资格与曝光窗口内按随机用户去重。") : List.of("隔离余量只被有效裁决消耗，复检通过或批准其他处置才释放。",
                "生成变更链和报废凭证，仓储回读最终裁决。");
        for (String quote : quotes) {
            var point = points.addObject().put("text", quote).put("quote", quote);
            point.putObject("reference").put("knowledgeId", "rule.trial").put("version", 1).put("sequence", 83);
            point.putObject("sourceLocation").put("startCodePoint", 0).put("endCodePoint", quote.length());
        }
        return points;
    }
}
