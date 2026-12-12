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
}
