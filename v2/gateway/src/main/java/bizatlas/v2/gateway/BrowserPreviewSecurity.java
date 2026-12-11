package bizatlas.v2.gateway;

import bizatlas.contract.error.ValidationException;

import java.net.URI;
import java.util.HashSet;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;
import org.springframework.security.oauth2.client.registration.InMemoryReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.server.DefaultServerOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.server.WebSessionServerOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.authentication.HttpStatusServerEntryPoint;
import org.springframework.security.web.server.authentication.RedirectServerAuthenticationSuccessHandler;
import org.springframework.security.web.server.csrf.CsrfToken;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;
import org.springframework.web.server.session.CookieWebSessionIdResolver;

import reactor.core.publisher.Mono;

/** 将浏览器会话限制在预览路径，已有 Bearer API 继续使用无状态过滤链。 */
@Configuration(proxyBeanMethods = false)
@Profile("browser-preview")
class BrowserPreviewSecurity {
    static final String ROOT = "/api/v2/web";
    static final String CLIENT = "bizatlas-v2-web";
    static final String CALLBACK = "/login/oauth2/code/" + CLIENT;
    private static final String SIGN_IN = "/oauth2/authorization/" + CLIENT;
    static final String ANSWER = "/assistant/reference/releases/{sequence}/answers";
    static final String GOVERNANCE_ENABLED = "bizatlas.gateway.web-governance-enabled";
    static final String READING_ENABLED = "bizatlas.gateway.web-reading-enabled";
    static final String PLANNING_ENABLED = "bizatlas.gateway.web-planning-enabled";
    static final String PLANNING_WRITE_ENABLED = "bizatlas.gateway.web-planning-write-enabled";

    @Bean
    ReactiveClientRegistrationRepository browserRegistration(@Value("${BIZATLAS_V2_ISSUER}") String issuer,
            @Value("${BIZATLAS_V2_WEB_CLIENT_ID}") String id, @Value("${BIZATLAS_V2_WEB_CLIENT_SECRET}") String secret,
            @Value("${BIZATLAS_V2_WEB_CALLBACK}") URI callback,
            @Value("${BIZATLAS_V2_WEB_INSECURE_LOOPBACK:false}") boolean insecure,
            @Value("${BIZATLAS_V2_WEB_ASSISTANT_ENABLED:false}") boolean assistant,
            @Value("${" + GOVERNANCE_ENABLED + ":false}") boolean governance,
            @Value("${" + READING_ENABLED + ":false}") boolean reading,
            @Value("${" + BrowserAccount.ENABLED + ":false}") boolean account,
            @Value("${" + BrowserAccount.MANAGEMENT_ENABLED + ":false}") boolean workspaceReaders,
            @Value("${" + BrowserAccount.REGISTRATION_SCOPE_ENABLED + ":false}") boolean organizationRegistration,
            @Value("${" + PLANNING_ENABLED + ":false}") boolean planning,
            @Value("${" + PLANNING_WRITE_ENABLED + ":false}") boolean planningWrites,
            @Value("${" + BrowserAssistantHistory.ENABLED + ":false}") boolean history,
            @Value("${" + BrowserAssistantHistory.WRITE_ENABLED + ":false}") boolean historyWrites,
            @Value("${BIZATLAS_V2_WEB_ASSISTANT_EXTERNAL_ENABLED:false}") boolean assistantExternal,
            @Value("${BIZATLAS_V2_WEB_ASSISTANT_ADMIN_ENABLED:false}") boolean modelAdministration,
            @Value("${BIZATLAS_V2_WEB_ASSISTANT_OPENAI_ENABLED:false}") boolean assistantOpenAi,
            @Value("${BIZATLAS_V2_WEB_ASSISTANT_CALCULATE_ENABLED:false}") boolean assistantCalculate,
            @Value("${BIZATLAS_V2_WEB_EMBEDDING_EXTERNAL_ENABLED:false}") boolean embeddingExternal,
            @Value("${BIZATLAS_V2_WEB_EMBEDDING_OPENAI_ENABLED:false}") boolean embeddingOpenAi,
            @Value("${bizatlas.gateway.reference-routes-enabled:false}") boolean referenceRoutes,
            @Value("${BIZATLAS_V2_WEB_RESEARCH_MEDIA_ENABLED:false}") boolean researchMedia,
            @Value("${server.address}") String address) {
        URI issuerUri = URI.create(issuer);
        boolean trustedIssuer = "https".equals(issuerUri.getScheme()) || insecure
                && "http".equals(issuerUri.getScheme()) && "127.0.0.1".equals(issuerUri.getHost());
        if (!CALLBACK.equals(callback.getPath()) || callback.getHost() == null || callback.getQuery() != null
                || callback.getFragment() != null || callback.getUserInfo() != null || !trustedIssuer
                || issuerUri.getHost() == null || issuerUri.getRawUserInfo() != null || id.isBlank() || secret.isBlank()
                || (insecure ? !("127.0.0.1".equals(address) && "127.0.0.1".equals(callback.getHost()) && "http".equals(callback.getScheme()))
                        : !"https".equals(callback.getScheme()))) {
            throw new ValidationException(GatewayErrorCode.PREVIEW_CALLBACK_INVALID);
        }
        Set<String> scopes = new HashSet<>(Set.of("openid", "catalog.read"));
        if (assistant) {
            scopes.addAll(Set.of("assistant.explain", "knowledge.membership.read",
                    "knowledge.search.read", "knowledge.assistant.context"));
        }
        if (governance) {
            scopes.addAll(BrowserGovernance.SCOPES);
        }
        if (reading) {
            scopes.add("knowledge.membership.read");
            if (referenceRoutes) scopes.add("knowledge.search.read");
            if (referenceRoutes && researchMedia) scopes.add("resource.reference.read");
        }
        if (account) {
            scopes.add("knowledge.membership.read");
            if (workspaceReaders) {
                scopes.add(BrowserAccount.MANAGEMENT_SCOPE);
                if (organizationRegistration) scopes.add(BrowserAccount.REGISTRATION_SCOPE);
            }
        }
        if (planning) {
            scopes.add(BrowserPlanning.READ_SCOPE);
            if (planningWrites) scopes.add(BrowserPlanning.WRITE_SCOPE);
        }
        if (history) {
            scopes.addAll(BrowserAssistantHistory.READ_SCOPES);
            if (modelAdministration) scopes.add(BrowserAssistantHistory.MODEL_ADMIN_SCOPE);
            if (historyWrites) scopes.addAll(BrowserAssistantHistory.WRITE_SCOPES);
        }
        if (assistantExternal && (assistant || history || governance)) {
            scopes.add("assistant.model.external");
            if (assistantOpenAi) scopes.add("assistant.model.openai");
        }
        if (assistantCalculate && (assistant || history)) scopes.add("assistant.calculate");
        if (embeddingExternal && (reading || assistant || history)) scopes.add("search.embedding.external");
        // 全文向量和目录向量对应独立供应商用途，浏览器只申请明确开启的 scope。
        if (embeddingOpenAi && (assistant || history)) scopes.add("search.embedding.openai");
        var registration = ClientRegistrations.fromIssuerLocation(issuer).registrationId(CLIENT).clientId(id).clientSecret(secret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC).redirectUri(callback.toString())
                .scope(scopes).build();
        return new InMemoryReactiveClientRegistrationRepository(registration);
    }

    @Bean
    CookieWebSessionIdResolver webSessionIdResolver(@Value("${BIZATLAS_V2_WEB_INSECURE_LOOPBACK:false}") boolean insecure) {
        var resolver = new CookieWebSessionIdResolver();
        resolver.setCookieName(insecure ? "BIZATLAS_V2_PREVIEW_SESSION" : "__Host-bizatlas-v2-session");
        // 登录回调是发行者发起的顶层 GET，服务端随后核对请求状态和 PKCE。
        resolver.addCookieInitializer(cookie -> cookie.path("/").httpOnly(true).secure(!insecure).sameSite("Lax"));
        return resolver;
    }

    @Bean
    WebSessionServerOAuth2AuthorizedClientRepository browserClients() {
        return new WebSessionServerOAuth2AuthorizedClientRepository();
    }

    @Bean
    @Order(0)
    SecurityWebFilterChain browserRoutes(ServerHttpSecurity http, ReactiveClientRegistrationRepository registrations,
                                        WebSessionServerOAuth2AuthorizedClientRepository clients,
                                        @Value("${" + GOVERNANCE_ENABLED + ":false}") boolean governance,
                                        @Value("${" + READING_ENABLED + ":false}") boolean reading,
                                        @Value("${" + BrowserAccount.ENABLED + ":false}") boolean account,
                                        @Value("${" + BrowserAccount.MANAGEMENT_ENABLED + ":false}") boolean workspaceReaders,
                                        @Value("${" + PLANNING_ENABLED + ":false}") boolean planning,
                                        @Value("${" + PLANNING_WRITE_ENABLED + ":false}") boolean planningWrites,
                                        @Value("${" + BrowserAssistantHistory.ENABLED + ":false}") boolean history,
                                        @Value("${" + BrowserAssistantHistory.WRITE_ENABLED + ":false}") boolean historyWrites,
                                        @Value("${" + BrowserAssistantTasks.ENABLED + ":false}") boolean referenceTasks) {
        var resolver = new DefaultServerOAuth2AuthorizationRequestResolver(registrations);
        resolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
        var redirect = new RedirectServerAuthenticationSuccessHandler(
                governance ? "/manage" : reading ? "/map/atlas" : account ? "/account"
                        : history ? "/assistant" : "/dev/v2-reference");
        return http.securityMatcher(ServerWebExchangeMatchers.pathMatchers(ROOT + "/**", SIGN_IN, CALLBACK))
                .authorizeExchange(exchanges -> {
                    exchanges.pathMatchers(HttpMethod.GET, SIGN_IN, CALLBACK).permitAll()
                            .pathMatchers(HttpMethod.GET, ROOT + "/session", ROOT + "/catalog/releases/*/modules/*").authenticated()
                            .pathMatchers(HttpMethod.POST, ROOT + "/logout", ROOT + ANSWER).authenticated();
                    if (governance) {
                        exchanges.pathMatchers(ROOT + BrowserGovernance.PREFIX + "/**").authenticated();
                    }
                    if (reading) {
                        exchanges.pathMatchers(HttpMethod.GET, ROOT + BrowserPublication.PREFIX + "/**").authenticated();
                        exchanges.pathMatchers(HttpMethod.POST, BrowserSystemPack.PATH).authenticated();
                    }
                    if (account) {
                        String path = ROOT + BrowserAccount.PREFIX;
                        exchanges.pathMatchers(HttpMethod.GET, path + BrowserAccount.WORKSPACES).authenticated();
                        if (workspaceReaders) {
                            exchanges.pathMatchers(HttpMethod.GET, path + BrowserAccount.READERS, path + BrowserAccount.TEAM_ROLES,
                                    path + BrowserAccount.REFERENCE_ROLES).authenticated();
                            exchanges.pathMatchers(HttpMethod.PUT, path + BrowserAccount.READERS,
                                    path + BrowserAccount.TEAM_ROLES, path + BrowserAccount.TEAM_MEMBERS,
                                    path + BrowserAccount.REFERENCE_ROLES).authenticated();
                        }
                    }
                    if (planning) {
                        String path = ROOT + BrowserPlanning.PREFIX;
                        exchanges.pathMatchers(HttpMethod.GET, path + BrowserPlanning.CAPABILITIES,
                                path + BrowserPlanning.PROJECTS, path + BrowserPlanning.REVISION,
                                path + BrowserPlanning.EVIDENCE, path + BrowserPlanning.CATALOG).authenticated();
                        exchanges.pathMatchers(HttpMethod.POST, path + BrowserPlanning.RECOMMENDATIONS).authenticated();
                        if (planningWrites) exchanges.pathMatchers(HttpMethod.POST, path + BrowserPlanning.PROJECTS,
                                path + BrowserPlanning.CHOICES).authenticated();
                    }
                    if (history) {
                        String path = ROOT + BrowserAssistantHistory.PREFIX;
                        exchanges.pathMatchers(HttpMethod.GET, path + BrowserAssistantHistory.SESSIONS,
                                path + BrowserAssistantHistory.SESSION, path + BrowserAssistantHistory.MEMORY, path + BrowserAssistantHistory.CAPABILITIES,
                                path + BrowserAssistantHistory.HEAD, path + BrowserAssistantHistory.MODELS,
                                path + BrowserAssistantHistory.MODEL_ADMIN, path + BrowserAssistantHistory.PERSONAL_MEMORY,
                                path + BrowserAssistantHistory.PERSONAL_MEMORY_SETTINGS, path + BrowserAssistantHistory.PERSONAL_MEMORY_CANDIDATES).authenticated();
                        if (historyWrites) {
                            exchanges.pathMatchers(HttpMethod.PUT, path + BrowserAssistantHistory.SESSION,
                                    path + BrowserAssistantHistory.LABEL, path + BrowserAssistantHistory.MEMORY, path + BrowserAssistantHistory.TURN,
                                    path + BrowserAssistantHistory.STREAM, path + BrowserAssistantHistory.PERSONAL_MEMORY_DETAIL,
                                    path + BrowserAssistantHistory.PERSONAL_MEMORY_SETTINGS, path + BrowserAssistantHistory.PERSONAL_MEMORY_CANDIDATE).authenticated()
                                .pathMatchers(HttpMethod.DELETE, path + BrowserAssistantHistory.PERSONAL_MEMORY_DETAIL).authenticated()
                                .pathMatchers(HttpMethod.POST, path + BrowserAssistantHistory.ARCHIVE, path + BrowserAssistantHistory.CANCEL)
                                .authenticated();
                        }
                    }
                    if (history && historyWrites && referenceTasks) {
                        String path = ROOT + BrowserAssistantTasks.PREFIX;
                        exchanges.pathMatchers(HttpMethod.GET, path + BrowserAssistantTasks.CAPABILITIES,
                                        path + BrowserAssistantTasks.DETAIL).authenticated()
                                .pathMatchers(HttpMethod.PUT, path + BrowserAssistantTasks.DETAIL).authenticated()
                                .pathMatchers(HttpMethod.POST, path + BrowserAssistantTasks.COMMAND).authenticated();
                    }
                    exchanges.anyExchange().denyAll();
                })
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(new HttpStatusServerEntryPoint(HttpStatus.UNAUTHORIZED)))
                .oauth2Login(login -> login.clientRegistrationRepository(registrations).authorizedClientRepository(clients)
                        .authorizationRequestResolver(resolver)
                        .authenticationSuccessHandler((exchange, authentication) -> {
                            // 初始化 CSRF 会再次轮换会话标识。先完成轮换，避免页面并发读和取消请求时丢失新 Cookie。
                            Mono<CsrfToken> csrf = exchange.getExchange().getRequiredAttribute(CsrfToken.class.getName());
                            return csrf.then(Mono.defer(() -> redirect.onAuthenticationSuccess(exchange, authentication)));
                        }))
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .build();
    }
}
