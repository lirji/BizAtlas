package bizatlas.v2.authority.application;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 两个研究包同时命中时，各保留优先成员并与原候选上限对齐。 */
class StructuredSearchCandidatesTest {
    @Test
    void preservesBothModulesAndFillsSlotsUsedBySharedMembers() {
        var primary = List.of("fixture.a@1", "fixture.shared@1", "fixture.a@2", "fixture.a@3");
        var secondary = List.of("fixture.b@1", "fixture.shared@1");
        assertEquals(List.of("fixture.a@1", "fixture.b@1", "fixture.shared@1", "fixture.a@2"),
                StructuredSearchCandidates.balancedPrefix(List.of(primary, secondary)));
        assertEquals(primary, StructuredSearchCandidates.balancedPrefix(List.of(primary)));
    }
}
