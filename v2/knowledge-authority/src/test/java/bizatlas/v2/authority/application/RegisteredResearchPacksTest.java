package bizatlas.v2.authority.application;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import bizatlas.v2.authority.application.SystemPackStore.Release;
import bizatlas.v2.authority.application.SystemPacks.Issue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 原生发行及子发行只解析已冻结包，历史种子仍受固定计划约束。 */
class RegisteredResearchPacksTest {
    private static final String NATIVE = "pkg.fixture.native";
    private static final String LEGACY = "pkg.module.hrm-employee-transition";
    private static final long ONLINE = 1_000_000_000L;
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void nativeReleaseResolvesDependenciesFromItsOwnExactMembership() throws Exception {
        var calls = new ArrayList<String>();
        var registry = registry(calls, Map.of(
                NATIVE + "@2", pack("fixture.current@1", List.of(LEGACY + "@1")),
                LEGACY + "@1", pack("fixture.history@1", List.of())), Map.of());
        var issues = EnumSet.noneOf(Issue.class);
        var manifest = new Release(1, "reference", 99, 83, null, "seed-83");

        var membership = registry.resolve(manifest, NATIVE + "@2", List.of("fixture.direct@1"), issues);

        assertTrue(issues.isEmpty());
        assertEquals(Set.of("fixture.direct@1", "fixture.current@1", "fixture.history@1"), membership.cards());
        assertEquals(Set.of("fixture.current@1", "fixture.history@1"), membership.required());
        assertEquals(List.of("frozen:99:" + NATIVE + "@2", "frozen:99:" + LEGACY + "@1"), calls);
    }

    @Test
    void nativeOnlineChildDoesNotFallbackWhenAnExactPackageIsMissing() throws Exception {
        var calls = new ArrayList<String>();
        var registry = registry(calls, Map.of(NATIVE + "@2", pack("fixture.current@1", List.of(LEGACY + "@1"))),
                Map.of(LEGACY + "@1", pack("fixture.history@1", List.of())));
        var issues = EnumSet.noneOf(Issue.class);
        var manifest = new Release(1, "reference", 100, ONLINE, null, "seed-83");
        var membership = registry.resolve(manifest, NATIVE + "@2", List.of(), issues);

        assertEquals(Set.of(Issue.REQUIRED_UNAVAILABLE), issues);
        assertEquals(Set.of("fixture.current@1"), membership.cards());
        assertEquals(List.of("frozen:100:" + NATIVE + "@2", "frozen:100:" + LEGACY + "@1"), calls);
    }

    @Test
    void historicalSeedAndItsOnlineChildRetainClassPathAllowList() throws Exception {
        var calls = new ArrayList<String>();
        var registry = registry(calls, Map.of(NATIVE + "@2", pack("fixture.current@1", List.of())),
                Map.of(LEGACY + "@1", pack("fixture.history@1", List.of())));
        for (long sequence : List.of(81L, ONLINE)) {
            var issues = EnumSet.noneOf(Issue.class);
            var manifest = new Release(1, "reference", sequence, sequence, 81L, "seed-81");
            assertEquals(Set.of("fixture.history@1"), registry.resolve(manifest, LEGACY + "@1", List.of(), issues).cards());
            assertTrue(issues.isEmpty());

            assertTrue(registry.resolve(manifest, NATIVE + "@2", List.of(), issues).cards().isEmpty());
            assertEquals(Set.of(Issue.REQUIRED_UNAVAILABLE), issues);
        }
        assertEquals(List.of("registered:" + LEGACY + "@1", "registered:" + LEGACY + "@1"), calls);
    }

    private RegisteredResearchPacks registry(List<String> calls, Map<String, String> frozen, Map<String, String> registered)
            throws Exception {
        var store = (SystemPackStore) Proxy.newProxyInstance(SystemPackStore.class.getClassLoader(),
                new Class<?>[]{SystemPackStore.class}, (self, method, args) -> {
                    String key = args[1] + "@" + args[2];
                    return switch (method.getName()) {
                        case "frozenPack" -> {
                            calls.add("frozen:" + ((Release) args[0]).manifestId() + ":" + key);
                            yield frozen.get(key);
                        }
                        case "registeredPack" -> {
                            calls.add("registered:" + key);
                            yield registered.get(key);
                        }
                        default -> throw new AssertionError(method.getName());
                    };
                });
        return new RegisteredResearchPacks(store, json);
    }

    private String pack(String card, List<String> dependencies) {
        return json.writeValueAsString(Map.of("members", List.of(Map.of("ref", card, "role", "REQUIRED")),
                "dependsOn", dependencies));
    }
}
