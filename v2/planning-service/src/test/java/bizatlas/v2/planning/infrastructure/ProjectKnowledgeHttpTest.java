package bizatlas.v2.planning.infrastructure;

import java.net.URI;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.planning.application.ProjectWrites;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProjectKnowledgeHttpTest {
    @Test
    void onlyContainerModeAcceptsPrivateAuthority() {
        var authority = URI.create("http://authority:18814");
        assertDoesNotThrow(() -> new ProjectKnowledgeHttp(authority, true));
        assertDoesNotThrow(() -> new ProjectKnowledgeHttp(URI.create("http://127.0.0.1:28814"), false));
        assertThrows(BusinessException.class, () -> new ProjectKnowledgeHttp(authority, false));
    }

    @Test
    void containerRejectsOtherDestinationsAndAdditionalUriParts() {
        for (String forbidden : new String[]{
                "http://127.0.0.1:18814", "http://authority.dev-infra:18814", "http://authority:18815",
                "http://before@authority:18814", "http://authority:18814/path", "http://authority:18814/?to=other",
                "http://authority:18814/#another", "https://authority:18814"}) {
            assertEquals(ProjectWrites.Reason.UNAVAILABLE, assertThrows(BusinessException.class,
                    () -> new ProjectKnowledgeHttp(URI.create(forbidden), true)).error());
        }
    }
}
