package bizatlas.v2.production.infrastructure;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import bizatlas.v2.production.application.ContentTaskEvidence;
import bizatlas.v2.production.application.ContentTasks.Delivery;
import bizatlas.v2.production.application.ContentTasks.Summary;
import bizatlas.v2.production.application.ContentTasks.Target;
import bizatlas.v2.production.application.DraftCaller;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** 只向配置的权威回环地址发送用户原始凭证；仅消费状态码。 */
@Component
class AuthorityContentTaskEvidence implements ContentTaskEvidence {
    private static final String PATH = "/api/v2/knowledge/reference/governance/content-task-delivery/verify";
    private static final Duration TIMEOUT = Duration.ofSeconds(4);
    private final URI endpoint;
    private final ObjectMapper json;
    private final HttpClient http;

    AuthorityContentTaskEvidence(@Value("${bizatlas.production.authority-origin:}") String origin, ObjectMapper json) {
        endpoint = origin.isBlank() ? null : AuthorityDraftBaseClient.loopback(origin).resolve(PATH);
        this.json = json;
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    }

    @Override
    public Decision verify(DraftCaller caller, String workspace, Delivery delivery, Summary task) {
        if (endpoint == null) return Decision.UNAVAILABLE;
        if (caller.token() == null || caller.token().isBlank()) return Decision.FORBIDDEN;
        try {
            var draft = task.draftId() == null || task.draftRevision() == null ? null : new Draft(task.draftId(), task.draftRevision());
            var input = new Input(delivery.release(), delivery.ref().id(), delivery.ref().version(), delivery.module(),
                    task.target(), workspace, draft);
            var request = HttpRequest.newBuilder(endpoint).timeout(TIMEOUT).header("Authorization", "Bearer " + caller.token())
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(input))).build();
            return switch (http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()) {
                case 204 -> Decision.VERIFIED;
                case 401, 403 -> Decision.FORBIDDEN;
                case 404 -> Decision.MISSING;
                case 422 -> Decision.CLASSIFICATION;
                default -> Decision.UNAVAILABLE;
            };
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Decision.UNAVAILABLE;
        } catch (IOException | JacksonException failure) {
            return Decision.UNAVAILABLE;
        }
    }

    private record Input(long release, String id, long version, String module, Target target, String workspace, Draft draft) {}
    private record Draft(String id, long revision) {}
}
