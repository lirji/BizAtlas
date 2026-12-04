package bizatlas.v2.production.infrastructure;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Set;
import java.util.regex.Pattern;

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
    private static final int MAX_TASK_DOMAINS = 256;
    private static final Pattern DOMAIN = Pattern.compile("[a-z][a-z0-9.-]{0,190}");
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
    public Permission check(DraftCaller caller, Scope scope, Use use) {
        if (scope == null) return Permission.denied(Decision.FORBIDDEN);
        if (!live()) return scope.administrator() ? Permission.full() : Permission.denied(Decision.FORBIDDEN);
        if (caller.token() == null || caller.token().isBlank()) return Permission.denied(Decision.FORBIDDEN);
        try {
            String path = use == Use.CONTENT_TASK ? PATH + "/content-tasks?includeDomains=true" : PATH;
            return authority.get().uri(path, scope.workspaceKey()).headers(headers -> headers.setBearerAuth(caller.token()))
                    .exchange((request, response) -> {
                        if (response.getStatusCode().value() == 401 || response.getStatusCode().value() == 403) {
                            return Permission.denied(Decision.FORBIDDEN);
                        }
                        if (!response.getStatusCode().is2xxSuccessful()) return Permission.denied(Decision.UNAVAILABLE);
                        var access = response.bodyTo(Access.class);
                        if (access == null || !scope.workspaceKey().equals(access.workspace()) || access.policyEpoch() < 0) {
                            return Permission.denied(Decision.UNAVAILABLE);
                        }
                        if (!scope.accountLogin().equals(access.account())) return Permission.denied(Decision.FORBIDDEN);
                        return use == Use.CONTENT_TASK ? taskPermission(access.domains()) : Permission.full();
                    });
        } catch (RestClientException failure) {
            return Permission.denied(Decision.UNAVAILABLE);
        }
    }

    private static Permission taskPermission(Set<String> domains) {
        // 老版 Authority 的成功回执已证明原全域资格，缺省领域仅用于向后兼容。
        if (domains == null || domains.equals(Set.of(ALL_DOMAINS))) return Permission.full();
        if (domains.isEmpty() || domains.size() > MAX_TASK_DOMAINS
                || domains.stream().anyMatch(domain -> domain == null || !DOMAIN.matcher(domain).matches())) {
            return Permission.denied(Decision.UNAVAILABLE);
        }
        return new Permission(Decision.ALLOWED, Set.copyOf(domains));
    }

    private record Access(String workspace, String account, long policyEpoch, Set<String> domains) {}
}
