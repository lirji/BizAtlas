package bizatlas.v2.gateway;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AllAuthoritiesReactiveAuthorizationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;

/** JWT 校验及路由 scope 校验先于转发，工作空间权限由业务服务复核。 */
@Configuration(proxyBeanMethods = false)
class GatewaySecurity {
    @Bean
    SecurityWebFilterChain routes(ServerHttpSecurity http) {
        return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .authorizeExchange(exchange -> exchange
                        .pathMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/readiness").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/v2/catalog/**").hasAuthority("SCOPE_catalog.read")
                        .pathMatchers(HttpMethod.GET, ReferenceReadRoutes.SEARCH).hasAuthority("SCOPE_catalog.read")
                        .pathMatchers(HttpMethod.GET, ReferenceReadRoutes.KNOWLEDGE_SEARCH, ReferenceReadRoutes.KNOWLEDGE_SEARCH_PAGE).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities(
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.search.read"))
                        .pathMatchers(HttpMethod.GET, ReferenceReadRoutes.GRAPH, ReferenceReadRoutes.RELEASE_HEAD)
                            .hasAuthority("SCOPE_knowledge.membership.read")
                        .pathMatchers(HttpMethod.GET, ReferenceReadRoutes.IMAGE).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities(
                                        "SCOPE_knowledge.membership.read", "SCOPE_resource.reference.read"))
                        .pathMatchers(HttpMethod.POST, ReferenceReadRoutes.EXPLANATION).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities(
                                        "SCOPE_knowledge.membership.read", "SCOPE_assistant.explain"))
                        .pathMatchers(HttpMethod.POST, ReferenceReadRoutes.CALCULATE).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities(
                                        "SCOPE_knowledge.membership.read", "SCOPE_assistant.calculate"))
                        .pathMatchers(HttpMethod.POST, ReferenceReadRoutes.ANSWER, ReferenceReadRoutes.ANSWER_STREAM).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities("SCOPE_assistant.explain",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.search.read", "SCOPE_knowledge.assistant.context"))
                        .pathMatchers(HttpMethod.POST, ReferenceReadRoutes.ANSWER_TOOLS).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities("SCOPE_assistant.explain", "SCOPE_assistant.tools.read"))
                        .pathMatchers(HttpMethod.GET, ReferenceReadRoutes.MODEL_ADMIN).hasAuthority("SCOPE_assistant.model.admin")
                        .pathMatchers(HttpMethod.GET, ReferenceReadRoutes.TEAM_MEMORY).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.read",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .pathMatchers(HttpMethod.PUT, ReferenceReadRoutes.TEAM_MEMORY_DETAIL).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.read", "SCOPE_assistant.history.write",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .pathMatchers(HttpMethod.DELETE, ReferenceReadRoutes.TEAM_MEMORY_DETAIL).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.write",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .pathMatchers(HttpMethod.GET, ReferenceReadRoutes.MODELS).hasAuthority("SCOPE_assistant.explain")
                        .pathMatchers(HttpMethod.GET, ReferenceReadRoutes.HISTORY, ReferenceReadRoutes.HISTORY_DETAIL,
                                ReferenceReadRoutes.HISTORY_MEMORY, ReferenceReadRoutes.PERSONAL_MEMORY,
                                ReferenceReadRoutes.PERSONAL_MEMORY_SETTINGS, ReferenceReadRoutes.PERSONAL_MEMORY_CANDIDATES).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.read",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .pathMatchers(HttpMethod.PUT, ReferenceReadRoutes.HISTORY_DETAIL, ReferenceReadRoutes.HISTORY_LABEL,
                                ReferenceReadRoutes.HISTORY_MEMORY, ReferenceReadRoutes.PERSONAL_MEMORY_DETAIL,
                                ReferenceReadRoutes.PERSONAL_MEMORY_SETTINGS, ReferenceReadRoutes.PERSONAL_MEMORY_CANDIDATE).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.write",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .pathMatchers(HttpMethod.DELETE, ReferenceReadRoutes.PERSONAL_MEMORY_DETAIL).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.write",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .pathMatchers(HttpMethod.POST, ReferenceReadRoutes.HISTORY_ARCHIVE, ReferenceReadRoutes.HISTORY_TURN_CANCEL).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.write",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .pathMatchers(HttpMethod.PUT, ReferenceReadRoutes.HISTORY_TURN, ReferenceReadRoutes.HISTORY_TURN_STREAM).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.write",
                                        "SCOPE_assistant.explain", "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history",
                                        "SCOPE_knowledge.search.read", "SCOPE_knowledge.assistant.context"))
                        .pathMatchers(HttpMethod.GET, ReferenceReadRoutes.ASSISTANT_TASK_CAPABILITIES, ReferenceReadRoutes.ASSISTANT_TASK).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.read",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history", "SCOPE_knowledge.assistant.context"))
                        .pathMatchers(HttpMethod.PUT, ReferenceReadRoutes.ASSISTANT_TASK).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.read", "SCOPE_assistant.history.write",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history", "SCOPE_knowledge.assistant.context"))
                        .pathMatchers(HttpMethod.POST, ReferenceReadRoutes.ASSISTANT_TASK_CANCEL).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.write",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .pathMatchers(HttpMethod.POST, ReferenceReadRoutes.ASSISTANT_TASK_COMMAND).access(
                                AllAuthoritiesReactiveAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.read", "SCOPE_assistant.history.write",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history", "SCOPE_knowledge.assistant.context",
                                        "SCOPE_assistant.tools.read", "SCOPE_assistant.explain"))
                        .anyExchange().denyAll())
                .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))
                .build();
    }
}
