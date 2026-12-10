package bizatlas.v2.authority.infrastructure;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import bizatlas.contract.error.SystemException;
import bizatlas.v2.authority.GovernanceRelayErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GovernanceCompensationTest {
    private static final String EVENT_ID = "a45e5058-4387-4e62-8ea7-4285e21c4089";
    private final List<Object> calls = new ArrayList<>();
    private GovernanceRelay.ExhaustedDelivery candidate;
    private int affected = 1;
    private final GovernanceRelay relay = relay();

    @Test
    void compensatesOnlyTheOriginalEventOnceThenEscalates() {
        candidate = new GovernanceRelay.ExhaustedDelivery(EVENT_ID, 8, false, null);
        assertEquals(new GovernanceRelay.Compensation(EVENT_ID, "LEASE_EXPIRED", true), relay.compensate());
        assertEquals(List.of("EVENT_INVALID", "requeueAutomatically", EVENT_ID, 8), calls);
        calls.clear();
        candidate = new GovernanceRelay.ExhaustedDelivery(EVENT_ID, 8, true, "DELIVERY_UNCONFIRMED");
        assertEquals(new GovernanceRelay.Compensation(EVENT_ID, "DELIVERY_UNCONFIRMED", false), relay.compensate());
        assertEquals(List.of("EVENT_INVALID", "requireManualRecovery", EVENT_ID, "DELIVERY_UNCONFIRMED"), calls);
    }

    @Test
    void invalidEventIsEscalatedImmediately() {
        candidate = new GovernanceRelay.ExhaustedDelivery(EVENT_ID, 1, false, "EVENT_INVALID");
        assertEquals(new GovernanceRelay.Compensation(EVENT_ID, "EVENT_INVALID", false), relay.compensate());
        assertEquals(List.of("EVENT_INVALID", "requireManualRecovery", EVENT_ID, "EVENT_INVALID"), calls);
    }

    @Test
    void onlyReportsACommittedTransition() {
        assertNull(relay.compensate());
        candidate = new GovernanceRelay.ExhaustedDelivery(EVENT_ID, 8, false, "DELIVERY_UNCONFIRMED");
        affected = 0;
        var failure = assertThrows(SystemException.class, relay::compensate);
        assertEquals(GovernanceRelayErrorCode.RECOVERY_WRITE_FAILED, failure.error());
    }

    private GovernanceRelay relay() {
        var mapper = (GovernanceRelayMapper) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{GovernanceRelayMapper.class}, (instance, method, args) -> switch (method.getName()) {
                    case "exhaustedDelivery" -> {
                        calls.add(args[0]);
                        yield candidate;
                    }
                    case "requeueAutomatically", "requireManualRecovery" -> {
                        calls.add(method.getName());
                        calls.addAll(Arrays.asList(args));
                        yield affected;
                    }
                    default -> throw new AssertionError(method.getName());
                });
        var transaction = new TransactionTemplate() {
            @Override public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };
        return new GovernanceRelay(mapper, transaction,
                "jdbc:mysql://127.0.0.1:3306/bizatlas_v2_governance_sandbox_test", "127.0.0.1:9876",
                "bizatlas_v2_knowledge_governance_daily");
    }
}
