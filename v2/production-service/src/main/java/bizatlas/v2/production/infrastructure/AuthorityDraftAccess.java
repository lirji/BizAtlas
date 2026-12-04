package bizatlas.v2.production.infrastructure;

import java.net.http.HttpClient;
import java.time.Duration;

import bizatlas.v2.production.application.DraftAccess;
import bizatlas.v2.production.application.DraftCaller;
import bizatlas.v2.production.application.DraftReadStore.Scope;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** 对接固定 Authority 地址，只转发原调用者凭证和本次请求的实际空间。 */
@Component
class AuthorityDraftAccess implements DraftAccess {
    private static final String PATH = "/api/v2/identity/production/workspaces/{workspace}";
    private final RestClient authority;

    AuthorityDraftAccess(@Value("${bizatlas.production.authority-origin:}") String configured) {
        if (configured.isBlank()) {
            authority = null;
        } else {
            var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
                    .followRedirects(HttpClient.Redirect.NEVER).build();
            var factory = new JdkClientHttpRequestFactory(http);
            factory.setReadTimeout(Duration.ofSeconds(4));
            authority = RestClient.builder().baseUrl(AuthorityDraftBaseClient.loopback(configured).toString())
                    .requestFactory(factory).build();
        }
    }

    @Override public boolean live() { return authority != null; }

    @Override
    public Decision check(DraftCaller caller, Scope scope, Use use) {
        if (scope == null) return Decision.FORBIDDEN;
        if (!live()) return scope.administrator() ? Decision.ALLOWED : Decision.FORBIDDEN;
        if (caller.token() == null || caller.token().isBlank()) return Decision.FORBIDDEN;
        try {
            String path = use == Use.CONTENT_TASK ? PATH + "/content-tasks" : PATH;
            return authority.get().uri(path, scope.workspaceKey()).headers(headers -> headers.setBearerAuth(caller.token()))
                    .exchange((request, response) -> {
                        if (response.getStatusCode().value() == 401 || response.getStatusCode().value() == 403) {
                            return Decision.FORBIDDEN;
                        }
                        if (!response.getStatusCode().is2xxSuccessful()) return Decision.UNAVAILABLE;
                        var access = response.bodyTo(Access.class);
                        if (access == null || !scope.workspaceKey().equals(access.workspace()) || access.policyEpoch() < 0) {
                            return Decision.UNAVAILABLE;
                        }
                        return scope.accountLogin().equals(access.account()) ? Decision.ALLOWED : Decision.FORBIDDEN;
                    });
        } catch (RestClientException failure) {
            return Decision.UNAVAILABLE;
        }
    }

    private record Access(String workspace, String account, long policyEpoch) {}
}
