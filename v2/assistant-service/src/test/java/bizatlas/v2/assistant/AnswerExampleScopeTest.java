package bizatlas.v2.assistant;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnswerExampleScopeTest {
    @Test
    void distinguishesIndividualPiecesFromEnumerationAndThresholds() {
        assertTrue(AnswerExampleScope.mismatched("该批用料要求是什么？", "原批次领用 36 枚，留在原工单。"));
        assertTrue(AnswerExampleScope.mismatched("有36件时呢？", "原批次领用36枚，留在原工单。"));
        assertFalse(AnswerExampleScope.mismatched("有36枚时呢？", "领用36枚时须按原批次核对。"));
        assertFalse(AnswerExampleScope.mismatched("如何核对？", "超过36枚须双人清点。"));
        assertFalse(AnswerExampleScope.mismatched("版本如何映射？", "按版本 3 枚举允许的目标字段。"));
    }

    @Test
    void excludesOtherCampaignValuesAndArithmetic() {
        String question = "两组各随机抽 200 人。活动组净 22 单，对照组净 14 单。每增一单毛贡献 30 元，活动额外支出 300 元。如何解释？";

        assertTrue(AnswerExampleScope.mismatched(question,
                "可复算 15 增量净单及 ¥−60 增量贡献，归因切换不覆盖随机对照。"));
        assertTrue(AnswerExampleScope.mismatched(question, "活动组有 22 增量净单。"));
        assertTrue(AnswerExampleScope.mismatched(question, "估算式为 8×30−300＝−60 元。"));
        assertTrue(AnswerExampleScope.mismatched("两项分别是−¥30和−¥2，跟−¥32如何核对？", "−¥30 + −¥2 = −¥32。"));
        assertTrue(AnswerExampleScope.mismatched("贡献为¥60元时怎么复核？", "本次增量贡献为−¥60元。"));
    }

    @Test
    void excludesRecordedDispositionEvenWhenQuantitiesMatch() {
        String question = "车间将 6 件不合格品送返工，复检 4 件合格、2 件待报废审批。仓储可以释放多少？";

        assertTrue(AnswerExampleScope.mismatched(question, "6件异常，隔离确认后4件返工，2件直接报废。"));
        assertTrue(AnswerExampleScope.mismatched(question, "已批准报废2件。"));
        assertFalse(AnswerExampleScope.mismatched(question, "隔离余量只被有效裁决消耗，复检通过或批准其他处置才释放。"));
    }

    @Test
    void keepsOnlyDispositionConditionsStatedInTheQuestion() {
        String question = "车间已返工 2 件，接下来应怎么复检？";

        assertFalse(AnswerExampleScope.mismatched(question, "已返工2件时，应逐件复检并保留处置凭证。"));
        assertFalse(AnswerExampleScope.mismatched(question, "已返工2件则逐件复检。"));
        assertFalse(AnswerExampleScope.mismatched(question, "已返工2件，方可送检。"));
        assertTrue(AnswerExampleScope.mismatched(question, "已返工2件，今天完成复检。"));
        assertTrue(AnswerExampleScope.mismatched(question, "已返工3件时，应逐件复检。"));
        assertTrue(AnswerExampleScope.mismatched(question, "已报废2件时，应核对出库。"));
        assertTrue(AnswerExampleScope.mismatched("车间并非已返工2件，如何确认数量？", "已返工2件时，应逐件复检。"));
    }

    @Test
    void excludesRecordedBalanceButKeepsCloseRequirements() {
        String question = "财务总账借贷已经平衡，但制造成本明细比总账多一笔。月结开始前如何归因，能用平账科目吗？";

        assertTrue(AnswerExampleScope.mismatched(question, "即使借贷平衡仍挂50。"));
        assertFalse(AnswerExampleScope.mismatched(question, "同一主体、本币及期末状态，已完成对账可见。"));
        assertFalse(AnswerExampleScope.mismatched(question, "明确批准单并回写原科目，然后重新试算。"));
    }

    @Test
    void distinguishesTheNumberOfEntriesFromTheOutstandingAmount() {
        String question = "已挂账2笔，需要如何核对？";

        assertFalse(AnswerExampleScope.mismatched(question, "已挂账2笔时可逐笔核对来源凭证。"));
        assertTrue(AnswerExampleScope.mismatched(question, "已挂账2元。"));
        assertTrue(AnswerExampleScope.mismatched(question, "已挂账3笔。"));
        assertFalse(AnswerExampleScope.mismatched("已挂账1,234笔，需要如何核对？", "已挂账1,234笔时可逐笔核对来源凭证。"));
        assertFalse(AnswerExampleScope.mismatched("已挂账1234567笔。", "已挂账1,234,567笔时可逐笔核对来源凭证。"));
        assertTrue(AnswerExampleScope.mismatched("已挂账1,234笔。", "已挂账1,234,567笔时可逐笔核对来源凭证。"));
    }

    @Test
    void comparesFullSignedAmountsAcrossThousandsSeparators() {
        String question = "净贡献为−¥1,000.00时如何处理？";
        assertTrue(AnswerExampleScope.mismatched(question, "净贡献为−¥1,000,000。"));
        assertFalse(AnswerExampleScope.mismatched(question, "净贡献为−¥1000时按约定复核。"));
        assertTrue(AnswerExampleScope.mismatched(question, "净贡献为¥1,000时按约定复核。"));
    }

    @Test
    void keepsThresholdsAndQuestionInputs() {
        assertFalse(AnswerExampleScope.mismatched("本次可以继续投放吗？", "达到 25 增量净单才继续投放。"));
        assertFalse(AnswerExampleScope.mismatched("仓储如何审批放行？", "5件以下直接放行，超过5件需主管复核。"));
        assertFalse(AnswerExampleScope.mismatched("净贡献如何控制预算？", "若低于−¥100元则暂停投放。"));
        assertFalse(AnswerExampleScope.mismatched("计划涉及8张订单，净22单怎么核对？", "按22订单对应的业务凭据核对。"));
    }
}
