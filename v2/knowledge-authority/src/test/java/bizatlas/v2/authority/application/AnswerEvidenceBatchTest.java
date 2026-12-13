package bizatlas.v2.authority.application;

import java.lang.reflect.Proxy;
import java.util.List;

import bizatlas.v2.authority.application.MembershipRepository.AnswerDocument;
import bizatlas.v2.authority.application.VerifyMembership.Decision;
import bizatlas.v2.authority.domain.ExactKnowledge;
import bizatlas.v2.authority.domain.IdentitySubject;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 一次取证只读一批。策略变化时整批重试，不向助手交付缺项或过期的摘录。 */
class AnswerEvidenceBatchTest {
    private static final IdentitySubject READER = new IdentitySubject("fixture", "reader");
    private static final ExactKnowledge FIRST = new ExactKnowledge(83, "rule.fixture", 1);
    private static final ExactKnowledge SECOND = new ExactKnowledge(84, "rule.fixture", 2);
    private List<ExactKnowledge> rows = List.of(SECOND, FIRST);
    private int loads;
    private int confirmations;
    private int changes;
    private long epoch = 1;
    private boolean allowed = true;

    @Test
    void restoresRequestOrderIncludingRepeatedReferencesAfterRetry() {
        changes = 1;
        var refs = List.of(FIRST, SECOND, FIRST);
        var result = service().answerEvidence(READER, refs);
        assertEquals(Decision.MEMBER, result.decision());
        assertEquals(refs, result.value().stream().map(VerifyMembership.AnswerEvidence::reference).toList());
        assertEquals(List.of("83-2", "84-2", "83-2"), result.value().stream()
                .map(VerifyMembership.AnswerEvidence::title).toList());
        assertEquals(2, loads);
        assertEquals(2, confirmations);
    }

    @Test
    void rejectsWholeBatchOnMissingRowOrSubstitutedReleaseOrVersion() {
        for (var invalid : List.of(List.of(FIRST), List.of(FIRST, new ExactKnowledge(83, "rule.fixture", 2)),
                List.of(FIRST, new ExactKnowledge(84, "rule.fixture", 1)))) {
            rows = invalid;
            var result = service().answerEvidence(READER, List.of(FIRST, SECOND));
            assertEquals(Decision.ABSENT, result.decision());
            assertNull(result.value());
        }
        assertEquals(3, loads);
        assertEquals(3, confirmations);
    }

    @Test
    void keepsAuthorizationAndFinalCheckWhenEmptyOrDenied() {
        var read = service();
        assertEquals(List.of(), read.answerEvidence(READER, List.of()).value());
        allowed = false;
        assertEquals(Decision.FORBIDDEN, read.answerEvidence(READER, List.of(FIRST)).decision());
        assertEquals(Decision.FORBIDDEN, read.answerEvidence(READER, List.of()).decision());
        assertEquals(0, loads);
        assertEquals(3, confirmations);
    }

    @Test
    void withholdsBothAttemptsOnContinuousPolicyChanges() {
        changes = 2;
        var result = service().answerEvidence(READER, List.of(FIRST, SECOND));
        assertEquals(Decision.UNAVAILABLE, result.decision());
        assertNull(result.value());
        assertEquals(2, loads);
        assertEquals(2, confirmations);
    }

    private VerifyMembership service() {
        var store = (MembershipRepository) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{MembershipRepository.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "snapshotEpoch" -> epoch;
                    case "mayReadReference" -> allowed;
                    case "answerDocuments" -> {
                        assertEquals(List.of(FIRST, SECOND), args[0]);
                        loads++;
                        yield rows.stream().map(ref -> new AnswerDocument(ref.sequence(), ref.knowledgeId(),
                                ref.version(), "a".repeat(64), ref.sequence() + "-" + epoch, "原文", false,
                                "RULE", null)).toList();
                    }
                    case "currentEpoch" -> {
                        confirmations++;
                        if (confirmations <= changes) epoch++;
                        yield epoch;
                    }
                    default -> throw new AssertionError(method);
                });
        var manager = (PlatformTransactionManager) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{PlatformTransactionManager.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getTransaction" -> new SimpleTransactionStatus();
                    case "commit", "rollback" -> null;
                    default -> throw new AssertionError(method);
                });
        return new VerifyMembership(store, manager);
    }
}
