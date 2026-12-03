package bizatlas.v2.planning.infrastructure;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.planning.application.ProjectKnowledgeEvidence;
import bizatlas.v2.planning.application.ProjectWrites;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** 使用固定回环权威服务和原调用者权限读取发行证据，禁止跟随重定向。 */
@Component
final class ProjectKnowledgeHttp implements ProjectKnowledgeEvidence {
    private static final String RELEASE = "/api/v2/knowledge/reference/releases/{release}";
    private static final String LANE = "/api/v2/knowledge/planning/workspaces/{workspace}/lane";
    private final RestClient authority;

    ProjectKnowledgeHttp(@Value("${BIZATLAS_V2_AUTHORITY_ORIGIN:http://127.0.0.1:18814}") URI origin) {
        if (!"http".equals(origin.getScheme()) || !"127.0.0.1".equals(origin.getHost()) || origin.getPort() < 1
                || origin.getUserInfo() != null || origin.getQuery() != null || origin.getFragment() != null
                || (!origin.getPath().isEmpty() && !"/".equals(origin.getPath()))) {
            throw new BusinessException(ProjectWrites.Reason.UNAVAILABLE);
        }
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();
        var requestFactory = new JdkClientHttpRequestFactory(http);
        requestFactory.setReadTimeout(Duration.ofSeconds(5));
        authority = RestClient.builder().baseUrl(origin.toString()).requestFactory(requestFactory)
                .defaultStatusHandler(HttpStatusCode::isError, (request, response) -> {
                    throw switch (response.getStatusCode().value()) {
                        case 401, 403 -> new BusinessException(ProjectWrites.Reason.FORBIDDEN);
                        case 404 -> new BusinessException(ProjectWrites.Reason.MISSING);
                        default -> new BusinessException(ProjectWrites.Reason.UNAVAILABLE);
                    };
                }).build();
    }

    @Override
    public Lane lane(String bearer, String workspace, Long release) {
        return authority.get().uri(builder -> {
            var path = builder.path(LANE);
            if (release == null) return path.build(workspace);
            return path.queryParam("release", "{release}").build(workspace, release);
        }).headers(headers -> headers.setBearerAuth(bearer)).retrieve().body(Lane.class);
    }

    @Override
    public Snapshot snapshot(String bearer, long release, List<Selection> systems) {
        var choices = systems.stream().map(system -> system.topic() + "/" + system.module()).toArray(String[]::new);
        return authority.get().uri(builder -> {
            var route = builder.path(RELEASE + "/planning-evidence");
            if (choices.length > 0) route.queryParam("system", (Object[]) choices);
            return route.build(release);
        }).headers(headers -> headers.setBearerAuth(bearer)).retrieve().body(Snapshot.class);
    }

    @Override
    public RecommendationSnapshot recommendationIndex(String bearer, long release) {
        return authority.get().uri(RELEASE + "/planning-recommendation-index", release)
                .headers(headers -> headers.setBearerAuth(bearer)).retrieve().body(RecommendationSnapshot.class);
    }

    @Override
    public boolean current(String bearer, long release, long policyEpoch) {
        var receipt = authority.post().uri(RELEASE + "/memberships/verify", release)
                .headers(headers -> headers.setBearerAuth(bearer)).body(new EpochRequest(List.of()))
                .retrieve().body(EpochReceipt.class);
        return receipt != null && receipt.sequence() == release && receipt.policyEpoch() == policyEpoch
                && receipt.members() != null && receipt.members().isEmpty();
    }

    private record EpochRequest(List<String> references) {}
    private record EpochReceipt(long sequence, long policyEpoch, List<Exact> members) {}
}
