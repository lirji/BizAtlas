package bizatlas.v2.authority.application;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.function.Function;

import bizatlas.v2.authority.application.PublicationReadStore.Topic;
import bizatlas.v2.authority.application.VerifyMembership.Decision;
import bizatlas.v2.authority.domain.IdentitySubject;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 地图与搜索并行时，使用端只能拿到通过同一修订复核的目录和版本。 */
class ReadPublicationMapTest {
    private static final IdentitySubject READER = new IdentitySubject("fixture", "reader");
    private final ObjectMapper json = new ObjectMapper();
    private long epoch = 101;
    private int changes;
    private boolean allowed = true;
    private int snapshots;
    private int confirmations;
    private int loads;
    private int heads;

    @Test
    void retriesWholeAtlasAndSerializesOnlyConfirmedRevision() throws IOException {
        changes = 1;
        var result = publication().map(READER, 83L, "atlas", false);
        assertEquals(Decision.MEMBER, result.decision());
        assertEquals(102, result.policyEpoch());
        var wire = json.readTree(json.writeValueAsBytes(result.value()));
        assertEquals(result.policyEpoch(), wire.path("policyEpoch").asLong());
        assertEquals(83, wire.path("sequence").asLong());
        assertEquals("目录 102", wire.path("topics").get(0).path("title").asString());
        assertTrue(wire.path("selected").isNull());
        assertEquals(0, heads);
        assertCounts(2, 2);
    }

    @Test
    void defaultTopicRetainsSelectionWithoutExtraPolicyRead() throws IOException {
        var result = publication().map(READER, null, "fixture", false);
        assertEquals(Decision.MEMBER, result.decision());
        assertEquals(101, result.value().policyEpoch());
        assertEquals(84, result.value().sequence());
        assertEquals(result.value().topics().getFirst(), result.value().selected().topic());
        assertEquals(1, heads);
        assertCounts(1, 1);
    }

    @Test
    void withholdsMapOnPermissionDenialOrRepeatedPolicyChanges() throws IOException {
        var read = publication();
        allowed = false;
        var denied = read.map(READER, null, "atlas", false);
        assertEquals(Decision.FORBIDDEN, denied.decision());
        assertNull(denied.value());
        assertEquals(0, heads);
        assertCounts(1, 0);

        allowed = true;
        changes = 2;
        var unstable = read.map(READER, 83L, "atlas", false);
        assertEquals(Decision.UNAVAILABLE, unstable.decision());
        assertNull(unstable.value());
        assertCounts(3, 2);
    }

    private void assertCounts(int attempts, int expectedLoads) {
        assertEquals(attempts, snapshots);
        assertEquals(attempts, confirmations);
        assertEquals(expectedLoads, loads);
    }

    private ReadPublication publication() throws IOException {
        var membership = fixture(MembershipRepository.class, method -> switch (method) {
            case "snapshotEpoch" -> { snapshots++; yield epoch; }
            case "currentEpoch" -> {
                confirmations++;
                if (changes > 0) {
                    changes--;
                    epoch++;
                }
                yield epoch;
            }
            case "mayReadReference" -> allowed;
            case "headSequence" -> { heads++; yield 84L; }
            default -> throw new AssertionError(method);
        });
        var store = fixture(PublicationReadStore.class, method -> switch (method) {
            case "topics" -> {
                loads++;
                yield List.of(new Topic("fixture", "目录 " + epoch, "测试"));
            }
            case "topic" -> "{\"domains\":{},\"moduleGroups\":[],\"related\":[]}";
            case "cards", "flows" -> List.of();
            default -> throw new AssertionError(method);
        });
        var manager = fixture(PlatformTransactionManager.class, method -> switch (method) {
            case "getTransaction" -> new SimpleTransactionStatus();
            case "commit", "rollback" -> null;
            default -> throw new AssertionError(method);
        });
        return new ReadPublication(new VerifyMembership(membership, manager), membership, store, json, null, null);
    }

    private static <T> T fixture(Class<T> type, Function<String, Object> response) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> response.apply(method.getName())));
    }
}
