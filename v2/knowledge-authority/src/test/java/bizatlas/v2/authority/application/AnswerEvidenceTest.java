package bizatlas.v2.authority.application;

import java.util.List;

import bizatlas.v2.authority.domain.ExactKnowledge;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnswerEvidenceTest {
    private static final ExactKnowledge REF = new ExactKnowledge(83, "rule.fixture.allocation", 1);

    @Test
    void marksTheOriginalCodePointRangesEvenWhenAnExampleIsPartlyTruncated() {
        String rule = "📦" + "依原回执".repeat(73) + " ";
        String counterexample = "重复通知直接新增执行记录。";
        String document = rule + counterexample;
        var evidence = VerifyMembership.AnswerEvidence.from(REF, document("RULE", document, counterexample));
        assertEquals(new VerifyMembership.ExcerptRange(294, 300), evidence.answerPointExclusions().getFirst());
        assertEquals(document.substring(0, document.offsetByCodePoints(0, 300)), evidence.excerpt());
        assertEquals("a".repeat(64), evidence.inputSha256());
        assertTrue(evidence.truncated());
    }

    @Test
    void distinguishesAnExcerptWithoutTheExampleFromAnUnverifiableRule() {
        String rule = "依原回执".repeat(80);
        String counterexample = "示例错行。";
        var outside = VerifyMembership.AnswerEvidence.from(REF, document("RULE", rule + counterexample, counterexample));
        var unknown = VerifyMembership.AnswerEvidence.from(REF, document("RULE", rule, counterexample));
        var otherKind = VerifyMembership.AnswerEvidence.from(REF, document("FLOW", rule, null));
        assertEquals(List.of(), outside.answerPointExclusions());
        assertNull(unknown.answerPointExclusions());
        assertEquals(List.of(), otherKind.answerPointExclusions());
    }

    private static MembershipRepository.AnswerDocument document(String kind, String text, String example) {
        return new MembershipRepository.AnswerDocument(REF.sequence(), REF.knowledgeId(), REF.version(),
                "a".repeat(64), "受控文档", text, false, kind, example);
    }
}
