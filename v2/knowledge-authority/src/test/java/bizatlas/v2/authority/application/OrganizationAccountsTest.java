package bizatlas.v2.authority.application;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.authority.application.OrganizationAccounts.Grant;
import bizatlas.v2.authority.application.OrganizationAccounts.Role;
import bizatlas.v2.authority.domain.IdentitySubject;
import org.junit.jupiter.api.Test;

import static bizatlas.v2.authority.domain.WorkspaceAccountErrorCode.INVALID_REQUEST;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 团队领域权限只授给治理职责，历史记录仍保留同键结果与撤销入口。 */
class OrganizationAccountsTest {
    private static final IdentitySubject ADMIN = new IdentitySubject("http://127.0.0.1/realms/fixture", "team-admin");
    private static final String TEAM = "fixture-team";
    private static final String MEMBER = "fixture-member";
    private static final String DOMAIN = "alpha";

    @Test
    void newGrantsRequireAScopeTheRoleCanActuallyUse() {
        var fixture = new Fixture(null);
        for (var role : List.of(Role.READER, Role.EDITOR)) {
            var invalid = assertThrows(BusinessException.class, () ->
                    fixture.service.setRole(ADMIN, TEAM, UUID.randomUUID(), new Grant(MEMBER, role, DOMAIN, true)));
            assertEquals(INVALID_REQUEST, invalid.error());
        }
        assertTrue(fixture.writes.isEmpty());
        assertTrue(fixture.service.setRole(ADMIN, TEAM, UUID.randomUUID(), new Grant(MEMBER, Role.EDITOR, "*", true)).changed());
        assertTrue(fixture.service.setRole(ADMIN, TEAM, UUID.randomUUID(), new Grant(MEMBER, Role.REVIEWER, DOMAIN, true)).changed());
        assertEquals(List.of("grant", "advancePolicy", "audit", "grant", "advancePolicy", "audit"), fixture.writes);
    }

    @Test
    void replaysOldGrantAndAllowsScopedRevocationWithoutReauthorizing() throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256")
                .digest(String.join("\n", MEMBER, Role.EDITOR.code(), DOMAIN, "true").getBytes(StandardCharsets.UTF_8));
        var fixture = new Fixture(new OrganizationAccountStore.Recorded(hash, true, 17));
        var replay = fixture.service.setRole(ADMIN, TEAM, fixture.originalKey, new Grant(MEMBER, Role.EDITOR, DOMAIN, true));
        assertEquals(17, replay.policyEpoch());
        assertTrue(replay.granted());
        assertTrue(fixture.writes.isEmpty());
        var revoked = fixture.service.setRole(ADMIN, TEAM, UUID.randomUUID(), new Grant(MEMBER, Role.EDITOR, DOMAIN, false));
        assertFalse(revoked.granted());
        assertTrue(revoked.changed());
        assertEquals(43, revoked.policyEpoch());
        assertEquals(List.of("revoke", "advancePolicy", "audit"), fixture.writes);
    }

    private static final class Fixture {
        private final UUID originalKey = UUID.randomUUID();
        private final List<String> writes = new ArrayList<>();
        private final OrganizationAccounts service;

        private Fixture(OrganizationAccountStore.Recorded previous) {
            var accounts = stub(OrganizationAccountStore.class, (method, args) -> switch (method) {
                case "workspaceAdmin" -> new OrganizationAccountStore.Actor(1, 10);
                case "member" -> new OrganizationAccountStore.Member(11, "fixture-person", true);
                case "command" -> originalKey.toString().equals(args[2]) ? previous : null;
                case "hasBinding", "hasDomain" -> true;
                case "hasRole" -> previous != null && Role.EDITOR.code().equals(args[2]) && DOMAIN.equals(args[3]);
                case "grant", "revoke", "audit" -> record(method);
                default -> throw new AssertionError(method);
            });
            var policy = stub(WorkspaceAccountStore.class, (method, args) -> {
                assertEquals("advancePolicy", method);
                return record(method);
            });
            var governance = stub(GovernanceRepository.class, (method, args) -> {
                assertEquals("lockPolicy", method);
                return 42L;
            });
            service = new OrganizationAccounts(accounts, policy, governance);
        }

        private int record(String method) {
            writes.add(method);
            return 1;
        }
    }

    // 只替身本用例涉及的仓储调用，未登记调用直接令测试失败。
    private static <T> T stub(Class<T> type, BiFunction<String, Object[], Object> actions) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> actions.apply(method.getName(), args)));
    }
}
