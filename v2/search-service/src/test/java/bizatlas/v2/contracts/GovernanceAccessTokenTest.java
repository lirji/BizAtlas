package bizatlas.v2.contracts;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import bizatlas.contract.error.InfrastructureException;
import bizatlas.contract.error.ValidationException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GovernanceAccessTokenTest {
    private static final String REALM_PATH = "/realms/bizatlas-v2-daily";
    private static final String CLIENT = "bizatlas-v2-search-projection";
    private static final String SECRET = "local-fixture-not-a-credential";
    private static final List<String> SCOPES = List.of("knowledge.projection.read");

    @Test
    void renewsWithOnlyTheConfiguredIdentityAndNeverReturnsStaleTokenWhenIssuanceFails() throws Exception {
        var issuance = new AtomicInteger();
        var clock = new ClockFixture();
        var authority = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        authority.createContext(REALM_PATH + "/protocol/openid-connect/token", request -> {
            try (request) {
                var basic = Base64.getEncoder().encodeToString((CLIENT + ":" + SECRET).getBytes(StandardCharsets.US_ASCII));
                var form = new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (!("Basic " + basic).equals(request.getRequestHeaders().getFirst("Authorization"))
                        || !"POST".equals(request.getRequestMethod())
                        || !"grant_type=client_credentials&scope=knowledge.projection.read".equals(form)) {
                    request.sendResponseHeaders(400, -1);
                    return;
                }
                int latest = issuance.incrementAndGet();
                var scope = latest == 2 ? "invalid" : SCOPES.getFirst();
                byte[] reply = ("""
                        {"access_token":"fixture.%d.token","token_type":"Bearer","expires_in":60,"scope":"%s"}
                        """.formatted(latest, scope)).getBytes(StandardCharsets.UTF_8);
                request.sendResponseHeaders(200, reply.length);
                request.getResponseBody().write(reply);
            }
        });
        authority.start();
        var issuer = URI.create("http://127.0.0.1:" + authority.getAddress().getPort() + REALM_PATH);
        try (var token = new GovernanceAccessToken(new ObjectMapper(), issuer, CLIENT, SECRET, SCOPES, clock)) {
            assertEquals("fixture.1.token", token.bearer());
            assertEquals("fixture.1.token", token.bearer());
            assertEquals(1, issuance.get());
            clock.now.set(clock.instant().plusSeconds(46));
            assertThrows(InfrastructureException.class, token::bearer);
            assertEquals("fixture.3.token", token.bearer());
            assertEquals(3, issuance.get());
        } finally {
            authority.stop(0);
        }
    }

    @Test
    void refusesEndpointsAndCredentialsOutsideTheDeploymentBoundary() {
        var json = new ObjectMapper();
        assertThrows(ValidationException.class, () -> new GovernanceAccessToken(json,
                URI.create("http://external.invalid:8080" + REALM_PATH), CLIENT, SECRET, SCOPES));
        assertThrows(ValidationException.class, () -> new GovernanceAccessToken(json,
                URI.create("http://127.0.0.1:8080" + REALM_PATH), CLIENT, "", SCOPES));
    }

    private static final class ClockFixture extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.EPOCH);

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    }
}
