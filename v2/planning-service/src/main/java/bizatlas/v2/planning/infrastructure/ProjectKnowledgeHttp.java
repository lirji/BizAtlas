package bizatlas.v2.planning.infrastructure;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

import bizatlas.contract.error.BusinessException;
import bizatlas.v2.planning.ProjectEvidenceErrorCode;
import bizatlas.v2.planning.application.ProjectKnowledgeEvidence;
import bizatlas.v2.planning.application.ProjectReadStore;
import bizatlas.v2.planning.application.ProjectWrites;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** 使用本机或隔离容器内的固定权威服务及调用者权限读取发行证据，禁止跟随重定向。 */
@Component
final class ProjectKnowledgeHttp implements ProjectKnowledgeEvidence {
    private static final String RELEASE = "/api/v2/knowledge/reference/releases/{release}";
    private static final String WORKSPACE = "/api/v2/knowledge/planning/workspaces/{workspace}";
    private static final String LANE = WORKSPACE + "/lane";
    private static final String WORKSPACE_RELEASE = WORKSPACE + "/releases/{release}";
    private final RestClient authority;

    ProjectKnowledgeHttp(@Value("${BIZATLAS_V2_AUTHORITY_ORIGIN:http://127.0.0.1:18814}") URI origin,
                         @Value("${bizatlas.planning.isolated-container:false}") boolean isolatedContainer) {
        // 权威请求携带调用者令牌，容器模式只允许指定服务身份和端口。
        boolean allowedAddress = isolatedContainer
                ? "authority".equals(origin.getHost()) && origin.getPort() == 18814
                : "127.0.0.1".equals(origin.getHost()) && origin.getPort() > 0 && origin.getPort() <= 65_535;
        if (!"http".equals(origin.getScheme()) || !allowedAddress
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
        return lane(LANE, bearer, workspace, release, List.of());
    }

    @Override
    public Lane writeLane(String bearer, String workspace, Long release, List<Selection> systems) {
        return lane(LANE + "/write", bearer, workspace, release, systems);
    }

    private Lane lane(String route, String bearer, String workspace, Long release, List<Selection> systems) {
        return authority.get().uri(builder -> {
            var path = builder.path(route);
            if (!systems.isEmpty()) path.queryParam("system", systemKeys(systems));
            if (release == null) return path.build(workspace);
            return path.queryParam("release", "{release}").build(workspace, release);
        }).headers(headers -> headers.setBearerAuth(bearer)).retrieve()
                .onStatus(status -> status.value() == 400, (request, response) -> {
                    throw new BusinessException(systems.isEmpty() ? ProjectWrites.Reason.INVALID : ProjectWrites.Reason.SYSTEM_UNAVAILABLE);
                }).body(Lane.class);
    }

    @Override
    public Snapshot snapshot(String bearer, String workspace, long release, List<Selection> systems) {
        var choices = systemKeys(systems);
        boolean reference = "reference".equals(workspace);
        return readIndex(reference, () -> authority.get().uri(builder -> {
            var route = builder.path(reference ? RELEASE + "/planning-evidence" : WORKSPACE_RELEASE + "/evidence");
            if (choices.length > 0) route.queryParam("system", (Object[]) choices);
            return reference ? route.build(release) : route.build(workspace, release);
        }).headers(headers -> headers.setBearerAuth(bearer)).retrieve().body(Snapshot.class));
    }

    @Override
    public RecommendationSnapshot recommendationIndex(String bearer, String workspace, Long release) {
        boolean reference = "reference".equals(workspace);
        if (release == null) {
            return readIndex(reference, () -> authority.get().uri(WORKSPACE + "/recommendation-index", workspace)
                    .headers(headers -> headers.setBearerAuth(bearer)).retrieve().body(RecommendationSnapshot.class));
        }
        String route = reference ? RELEASE + "/planning-recommendation-index" : WORKSPACE_RELEASE + "/recommendation-index";
        Object[] parameters = reference ? new Object[]{release} : new Object[]{workspace, release};
        return readIndex(reference, () -> authority.get().uri(route, parameters)
                .headers(headers -> headers.setBearerAuth(bearer)).retrieve().body(RecommendationSnapshot.class));
    }

    @Override
    public boolean current(String bearer, ProjectReadStore.Scope scope, long release, long policyEpoch) {
        if (!"reference".equals(scope.workspaceKey())) {
            var receipt = lane(bearer, scope.workspaceKey(), release);
            return receipt != null && scope.workspaceKey().equals(receipt.workspace()) && scope.accountLogin().equals(receipt.account())
                    && EXPLORE_CHANNEL.equals(receipt.channel()) && Long.valueOf(release).equals(receipt.release())
                    && receipt.policyEpoch() == policyEpoch;
        }
        var receipt = authority.post().uri(RELEASE + "/memberships/verify", release)
                .headers(headers -> headers.setBearerAuth(bearer)).body(new EpochRequest(List.of()))
                .retrieve().body(EpochReceipt.class);
        return receipt != null && receipt.sequence() == release && receipt.policyEpoch() == policyEpoch
                && receipt.members() != null && receipt.members().isEmpty();
    }

    private static String[] systemKeys(List<Selection> systems) {
        return systems.stream().map(system -> system.topic() + "/" + system.module()).toArray(String[]::new);
    }

    private static <T> T readIndex(boolean reference, Supplier<T> request) {
        try {
            return request.get();
        } catch (BusinessException failure) {
            if (!reference && ProjectWrites.Reason.MISSING.equals(failure.error())) {
                throw new BusinessException(ProjectEvidenceErrorCode.EVIDENCE_SCOPE_UNAVAILABLE,
                        ProjectEvidenceErrorCode.EVIDENCE_SCOPE_UNAVAILABLE.message(), failure);
            }
            throw failure;
        } catch (RestClientException failure) {
            throw new BusinessException(ProjectWrites.Reason.UNAVAILABLE, ProjectWrites.Reason.UNAVAILABLE.message(), failure);
        }
    }

    private record EpochRequest(List<String> references) {}
    private record EpochReceipt(long sequence, long policyEpoch, List<Exact> members) {}
}
