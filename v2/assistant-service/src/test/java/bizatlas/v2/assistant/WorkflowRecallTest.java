package bizatlas.v2.assistant;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkflowRecallTest {
    private static final int LIMIT = 4;
    private static final String DESK = "ux.returns.inspection-desk@2";
    private static final String SCENARIO = "scn.supply.retail-return-inspection@3";
    private static final String EXAMPLE = "case.returns.vendor-portal@1";
    private static final String CAPABILITY = "cap.returns.issue-review@1";
    private static final String FLOW = "flow.returns.return-inspection-handoff@4";
    private static final List<String> INITIAL = List.of(DESK, SCENARIO, EXAMPLE, CAPABILITY);

    @Test
    void companionRequiresRetainedSameDomainTopicAndKeepsTheExactCandidateVersion() {
        var ranked = new ArrayList<>(INITIAL);
        ranked.addAll(List.of("rule.other.inspection-desk@1", "rule.returns.vendor-portal@1",
                "flow.returns.inspection-desk@5", "rule.returns.inspection-desk@7"));
        assertEquals(List.of(DESK, SCENARIO, CAPABILITY, "rule.returns.inspection-desk@7"),
                WorkflowRecall.companion(ranked, LIMIT));
        assertEquals(INITIAL, WorkflowRecall.companion(ranked.subList(0, 6), LIMIT));
    }

    @Test
    void recognizesProcedurePlanningIntent() {
        assertTrue(WorkflowRecall.requested("请梳理退货验收的操作流程。"));
        assertTrue(WorkflowRecall.requested("请说明验收异常交接的操作范围。"));
        assertFalse(WorkflowRecall.requested("退货验收交接是否成功？"));
        assertFalse(WorkflowRecall.requested("验收操作页面如何打开？"));
        assertFalse(WorkflowRecall.requested("请梳理 APS 和 MES 的改排下发流程"));
    }

    @Test
    void fillsOneExampleSlotWithACorroboratedWorkflow() {
        assertEquals(List.of(DESK, SCENARIO, FLOW, CAPABILITY), WorkflowRecall.select(withReserve(FLOW), LIMIT));
        var twoCases = List.of(DESK, "case.returns.official-example@1", SCENARIO, EXAMPLE, FLOW);
        assertEquals(List.of(DESK, "case.returns.official-example@1", SCENARIO, FLOW),
                WorkflowRecall.select(twoCases, LIMIT));
    }

    @Test
    void preservesOrderWhenAnotherDomainOrOnlyOneBusinessTermMatches() {
        assertEquals(INITIAL, WorkflowRecall.select(withReserve("flow.inventory.return-inspection-handoff@1"), LIMIT));
        assertEquals(INITIAL, WorkflowRecall.select(withReserve("flow.returns.inspection-reminder@1"), LIMIT));
        assertEquals(INITIAL, WorkflowRecall.select(withReserve("flow.returns.pre-return-inspections@1"), LIMIT));
        var exampleOnly = List.of(DESK, "scn.supply.other-work@1", "case.returns.return-inspection@1", CAPABILITY, FLOW);
        assertEquals(exampleOnly.subList(0, LIMIT), WorkflowRecall.select(exampleOnly, LIMIT));
    }

    @Test
    void keepsLeadingKnowledgeAndPositiveWorkflowResults() {
        var alreadyIncludesFlow = List.of(DESK, SCENARIO, EXAMPLE, "flow.returns.confirmation@1", FLOW);
        assertEquals(alreadyIncludesFlow.subList(0, LIMIT), WorkflowRecall.select(alreadyIncludesFlow, LIMIT));
        var firstIsOnlyExample = List.of(EXAMPLE, SCENARIO, DESK, CAPABILITY, FLOW);
        assertEquals(firstIsOnlyExample.subList(0, LIMIT), WorkflowRecall.select(firstIsOnlyExample, LIMIT));
    }

    @Test
    void considersOnlyOneReserveAndPreservesShortResults() {
        var rows = new ArrayList<>(withReserve("flow.returns.inventory-disposal@1"));
        rows.add(FLOW);
        assertEquals(INITIAL, WorkflowRecall.select(rows, LIMIT));
        assertEquals(INITIAL, WorkflowRecall.select(INITIAL, LIMIT));
        assertEquals(List.of(DESK), WorkflowRecall.select(List.of(DESK), LIMIT));
    }

    private static List<String> withReserve(String candidate) {
        var rows = new ArrayList<>(INITIAL);
        rows.add(candidate);
        return List.copyOf(rows);
    }

    @Test
    void onlyUsesTheMatchingLiveGateForConflictingReleaseResults() {
        assertTrue(WorkflowRecall.releaseRequested("灰度成功但目标仍是旧版本，能标记发布完成吗？"));
        assertFalse(WorkflowRecall.releaseRequested("灰度成功能标记发布完成吗？"));
        assertFalse(WorkflowRecall.releaseRequested("旧版本的发布记录在哪里？"));
        assertFalse(WorkflowRecall.releaseRequested("APS 与 MES 改排下发交接流程，灰度发布回执不一致"));
        var first = List.of("scn.store.catalog-drift@3", "check.store.walkthrough@1",
                "cap.store.propagation@2", "flow.store.product-catalog-release@1");
        var rows = new ArrayList<>(first);
        String gate = "rule.store.product-catalog-live-gate@2";
        rows.add(gate);
        assertEquals(List.of(first.getFirst(), gate, first.get(2), first.getLast()),
                WorkflowRecall.selectRelease(rows, LIMIT));
        for (String other : List.of("rule.supply.product-catalog-live-gate@2", "rule.store.catalog-live-gate@2",
                "rule.store.product-live-gate@2", "rule.store.product-catalog-cost@1", "rule.store.live-gate@1")) {
            rows.set(LIMIT, other);
            assertEquals(first, WorkflowRecall.selectRelease(rows, LIMIT));
        }
        rows.set(LIMIT, gate);
        rows.set(2, "rule.store.review@2");
        assertEquals(rows.subList(0, LIMIT), WorkflowRecall.selectRelease(rows, LIMIT));
        rows.set(2, first.get(2));
        rows.set(1, "cap.store.review@1");
        assertEquals(rows.subList(0, LIMIT), WorkflowRecall.selectRelease(rows, LIMIT));
    }

    @Test
    void doesNotApplyOneRegionsRecoveryToAnotherReleaseTarget() {
        String question = "西南区灰度返回成功，但华北区是旧版，能标记发布完成吗？";
        assertTrue(AnswerExampleScope.mismatched(question, "南区已经回填并恢复。"));
        assertTrue(AnswerExampleScope.mismatched(question, "华北区待查，东区允许扩量。"));
        String example = "北区可继续受策略管理；东区回填原版后等待成功读回。";
        assertTrue(AnswerExampleScope.mismatched("东区灰度通过，北区仍是旧版，能发布吗？", example));
        assertTrue(AnswerExampleScope.mismatched("A区灰度成功，B区仍是旧版，能发布吗？", example));
        assertFalse(AnswerExampleScope.mismatched("请举例说明各地区如何回填。", example));
        assertFalse(AnswerExampleScope.mismatched(question, "按地区核实版本。"));
    }
}
