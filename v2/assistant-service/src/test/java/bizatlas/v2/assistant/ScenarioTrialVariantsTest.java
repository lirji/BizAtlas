package bizatlas.v2.assistant;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 独立题面覆盖本机试算、外发门禁与历史复验。 */
class ScenarioTrialVariantsTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String READ_SCOPE = "knowledge.membership.read knowledge.assistant.context";
    private static final String CALCULATE_SCOPE = "assistant.calculate";
    private static final Jwt CALCULATOR = caller(READ_SCOPE + " " + CALCULATE_SCOPE);
    private static final Jwt EXTERNAL_MODEL = caller("assistant.model.external");
    private static final List<String> TRIAL_SCOPES = AssistantReadTools.scopes(CALCULATOR);
    private static final String CAMPAIGN = "实验组和对照组各随机抽取100人，实验组净订单为12单，对照组净订单为8单，"
            + "每新增一单毛贡献为5元，额外成本为10元，净增和净贡献是多少？";
    private static final String WAREHOUSE = "同批8件不合格品返工，复验通过5件，剩余3件待报废审批，仓库最多能放行多少件？";

    @Test
    void campaignVariantUsesThisQuestionsNumbersAndKeepsSignificanceOpen() {
        var points = campaignPoints();
        var result = ScenarioTrial.derive(CAMPAIGN, TRIAL_SCOPES, points);

        assertNotNull(result);
        assertEquals(ScenarioTrial.Kind.CAMPAIGN_ESTIMATE, result.kind());
        assertEquals(points.get(0).path("reference"), result.reference());
        assertTrue(result.lines().getFirst().contains("12%"));
        assertTrue(result.lines().getFirst().contains("8%"));
        assertTrue(result.lines().get(1).contains("4 个百分点"));
        assertTrue(result.lines().get(1).contains("净增 4 单"));
        assertTrue(result.lines().getLast().contains("= 10 元"));
        assertTrue(result.conditionsToConfirm().getLast().contains("不能据此断言统计显著性"));
        assertStaysLocal(CAMPAIGN);
    }

    @Test
    void acceptsFullwidthDigitsAndAnUnbrokenDecimal() {
        String question = "两组各随机选取 ５０ 人。活动组净成交为１１单，对照组净成交为７单。"
                + "每增一单毛贡献为２．２５元，活动额外支出为８元。请试算。";

        var result = ScenarioTrial.derive(question, TRIAL_SCOPES, campaignPoints());

        assertNotNull(result);
        assertTrue(result.lines().getFirst().contains("22%"));
        assertTrue(result.lines().getFirst().contains("14%"));
        assertTrue(result.lines().getLast().contains("= 1.00 元"));
        assertStaysLocal(question);
    }

    @Test
    void warehouseVariantGivesAnUpperLimitConditionalOnApproval() {
        var points = warehousePoints();
        var result = ScenarioTrial.derive(WAREHOUSE, TRIAL_SCOPES, points);

        assertNotNull(result);
        assertEquals(ScenarioTrial.Kind.RECHECK_LIMIT, result.kind());
        assertEquals(points.get(0).path("reference"), result.reference());
        assertTrue(result.lines().getFirst().contains("须取得有效放行批准"));
        assertTrue(result.lines().getFirst().contains("最多可释放 5 件"));
        assertTrue(result.lines().getLast().contains("3 件继续隔离"));
        assertTrue(result.conditionsToConfirm().getFirst().contains("复检放行回执和报废裁决"));
        assertTrue(result.conditionsToConfirm().getLast().contains("尚未核实实际放行和仓储过账状态"));
        assertStaysLocal(WAREHOUSE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"3 .25元", "3. 25元", "3 . 25元", "5²元", "５．２５元或６．００元"})
    void refusesAmbiguousCampaignAmountsWithoutSendingThemOutside(String amount) {
        String question = CAMPAIGN.replace("5元", amount);

        assertNull(ScenarioTrial.derive(question, TRIAL_SCOPES, campaignPoints()), question);
        assertStaysLocal(question);
    }

    @ParameterizedTest
    @ValueSource(strings = {"①00", "1 00", "１００或１２０"})
    void refusesAmbiguousSampleSizesWithoutSendingThemOutside(String sampleSize) {
        String question = CAMPAIGN.replace("100人", sampleSize + "人");

        assertNull(ScenarioTrial.derive(question, TRIAL_SCOPES, campaignPoints()), question);
        assertStaysLocal(question);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "同批Ⅷ件不合格品返工，复验通过Ⅴ件，剩余Ⅲ件待报废审批，仓库最多能放行多少件？",
            "同批⑧件不合格品返工，复验通过5件，剩余3件待报废审批，仓库最多能放行多少件？",
            "同批8件不合格品返工，复验通过5件，剩余3件待报废审批，仓库已经放行多少件？",
            "同批8件不合格品返工，复验通过5件，另批3件待报废审批，仓库最多能放行多少件？",
            "同批8件不合格品返工，复验通过5件，剩余4件待报废审批，仓库最多能放行多少件？"
    })
    void refusesUnverifiedWarehouseInputsWithoutSendingThemOutside(String question) {
        assertNull(ScenarioTrial.derive(question, TRIAL_SCOPES, warehousePoints()), question);
        assertStaysLocal(question);
    }

    @Test
    void keepsColloquialChineseQuantitiesLocalEvenWithoutASupportedCalculation() {
        String campaign = "实验组与对照组各一百人，订单十二单和八单，每多一单挣五元，追加花了十元，估下收益。";
        String warehouse = "同批八件返修后复验，五件合格，三件拟报废。";

        assertNull(ScenarioTrial.derive(campaign, TRIAL_SCOPES, campaignPoints()));
        assertNull(ScenarioTrial.derive(warehouse, TRIAL_SCOPES, warehousePoints()));
        assertStaysLocal(campaign);
        assertStaysLocal(warehouse);
    }

    @ParameterizedTest
    @ValueSource(strings = {"为什么活动复盘要结合对照组和毛贡献？", "返工后为什么要复验，报废通常怎样审批？"})
    void leavesConceptualQuestionsEligibleForAuthorizedModelUse(String question) {
        assertFalse(ConversationBusinessTools.usesLocalInputs(question));
        assertTrue(AssistantModel.maySendQuestion(EXTERNAL_MODEL, question));
        assertFalse(AssistantModel.maySendQuestion(CALCULATOR, question));
    }

    @Test
    void requiresCurrentReadAndCalculationScopesAndSameReleaseForBothPoints() {
        var points = campaignPoints();
        assertNotNull(ScenarioTrial.derive(CAMPAIGN, TRIAL_SCOPES, points));
        for (String scope : TRIAL_SCOPES) {
            var reduced = TRIAL_SCOPES.stream().filter(granted -> !granted.equals(scope)).toList();
            assertNull(ScenarioTrial.derive(CAMPAIGN, reduced, points), scope);
        }

        ((ObjectNode) points.get(1).path("reference")).put("sequence", 82);
        assertNull(ScenarioTrial.derive(CAMPAIGN, TRIAL_SCOPES, points));
    }

    @Test
    void replayHidesTrialWhenExactReleaseOrSavedResultNoLongerMatches() throws InterruptedException {
        var points = warehousePoints();
        var trial = ScenarioTrial.derive(WAREHOUSE, TRIAL_SCOPES, points);
        assertNotNull(trial);
        var answer = JSON.createObjectNode().put("sequence", 83);
        answer.set("points", points);
        answer.putArray("evidence").addObject().set("reference", trial.reference().deepCopy());
        answer.putObject("businessTools").set("scenarioTrial", JSON.valueToTree(trial));
        assertSame(answer, ConversationBusinessTools.replay(answer, CALCULATOR, null, WAREHOUSE));

        var noExactRead = caller("knowledge.membership.read " + CALCULATE_SCOPE);
        assertFalse(ConversationBusinessTools.replay(answer, noExactRead, null, WAREHOUSE)
                .path("businessTools").has("scenarioTrial"));

        var wrongRelease = answer.deepCopy();
        ((ObjectNode) wrongRelease.path("evidence").get(0).path("reference")).put("sequence", 82);
        assertFalse(ConversationBusinessTools.replay(wrongRelease, CALCULATOR, null, WAREHOUSE)
                .path("businessTools").has("scenarioTrial"));

        var changedResult = answer.deepCopy();
        ((ArrayNode) changedResult.path("businessTools").path("scenarioTrial").path("lines")).remove(0);
        assertFalse(ConversationBusinessTools.replay(changedResult, CALCULATOR, null, WAREHOUSE)
                .path("businessTools").has("scenarioTrial"));
        assertTrue(answer.path("businessTools").has("scenarioTrial"));
    }

    private static void assertStaysLocal(String question) {
        assertTrue(ConversationBusinessTools.usesLocalInputs(question), question);
        assertFalse(AssistantModel.maySendQuestion(EXTERNAL_MODEL, question), question);
    }

    private static Jwt caller(String scope) {
        return Jwt.withTokenValue("local").header("alg", "RS256").claim("scope", scope).build();
    }

    private static ArrayNode campaignPoints() {
        return points("metric.growth.net-increment-campaign",
                "用对照组和成熟实付估计净新增，用活动成本判断可否精算经营贡献。", "在固定相同资格与曝光窗口内按随机用户去重。");
    }

    private static ArrayNode warehousePoints() {
        return points("rule.p2m.defect.boundary",
                "隔离余量只被有效裁决消耗，复检通过或批准其他处置才释放。", "生成变更链和报废凭证，仓储回读最终裁决。");
    }

    private static ArrayNode points(String knowledgeId, String principle, String check) {
        var points = JSON.createArrayNode();
        for (String quote : List.of(principle, check)) {
            var point = points.addObject().put("text", quote).put("quote", quote);
            point.putObject("reference").put("knowledgeId", knowledgeId).put("version", 1).put("sequence", 83);
            point.putObject("sourceLocation").put("startCodePoint", 0).put("endCodePoint", quote.length());
        }
        return points;
    }
}
