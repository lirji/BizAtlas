package bizatlas.v2.assistant;

import bizatlas.contract.error.ValidationException;

import java.util.concurrent.Semaphore;

import bizatlas.v2.assistant.history.AssistantHistoryApi;
import bizatlas.v2.assistant.history.AssistantPersonalMemoryApi;
import bizatlas.v2.assistant.history.AssistantProductionGapApi;
import bizatlas.v2.assistant.history.AssistantHistoryConfiguration;
import bizatlas.v2.assistant.history.AssistantSessionWriteApi;
import bizatlas.v2.assistant.history.AssistantTeamMemoryApi;
import bizatlas.v2.assistant.tasks.AssistantTaskApi;
import bizatlas.v2.assistant.tasks.AssistantTaskConfiguration;
import jakarta.servlet.DispatcherType;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AllAuthoritiesAuthorizationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/** 为本机交互提供独立的 JWT HTTP 入口，MCP 仍使用标准流运行。 */
@Configuration(proxyBeanMethods = false)
@EnableAutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Import({AssistantReadApi.class, AssistantModelAdminApi.class, AssistantHistoryConfiguration.class, AssistantTurnApi.class, AssistantDraftCandidateApi.class,
        AssistantTaskConfiguration.class})
class AssistantHttpRuntime {
    private static final int MAX_ACTIVE_MODEL_REQUESTS = 2;

    /** 限于本机证据读取，避免模型及命令行客户端继承此生命周期。 */
    @Bean(destroyMethod = "close")
    AssistantReads assistantReads(io.micrometer.core.instrument.MeterRegistry meters) {
        return new AssistantReads(ReferenceAssistant.transport(), meters);
    }

    @Bean
    Semaphore modelSlots() {
        return new Semaphore(MAX_ACTIVE_MODEL_REQUESTS);
    }
    /** 按回环端口启动读服务，避免把同一进程的 MCP 配置暴露到 HTTP。 */
    static void serve() {
        var issuer = System.getenv("BIZATLAS_V2_ISSUER");
        if (issuer == null || issuer.isBlank()) {
            throw new ValidationException(AssistantErrorCode.OIDC_ISSUER_REQUIRED);
        }
        var app = new SpringApplication(AssistantHttpRuntime.class);
        app.setWebApplicationType(WebApplicationType.SERVLET);
        app.run("--server.address=127.0.0.1", "--server.port=" + System.getenv().getOrDefault("BIZATLAS_V2_ASSISTANT_PORT", "18825"),
                "--spring.application.name=bizatlas-v2-assistant", "--spring.ai.mcp.server.enabled=false",
                "--spring.security.oauth2.resourceserver.jwt.issuer-uri=" + issuer,
                "--spring.security.oauth2.resourceserver.jwt.audiences=bizatlas-v2",
                "--server.tomcat.threads.max=12", "--server.tomcat.threads.min-spare=2",
                "--management.endpoints.web.exposure.include=health", "--management.endpoint.health.probes.enabled=true");
    }

    @Bean
    SecurityFilterChain assistantSecurity(HttpSecurity http) throws Exception {
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(request -> request
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/readiness").permitAll()
                        .requestMatchers(HttpMethod.GET, "/internal/v2/openapi").hasAuthority("SCOPE_openapi.read")
                        .requestMatchers(HttpMethod.GET, AssistantModelAdminApi.PATH).hasAuthority("SCOPE_assistant.model.admin")
                        .requestMatchers(HttpMethod.GET, AssistantReadApi.MODELS).hasAuthority("SCOPE_assistant.explain")
                        .requestMatchers(HttpMethod.POST, AssistantReadApi.PATH).access(
                                AllAuthoritiesAuthorizationManager.hasAllAuthorities(
                                        "SCOPE_assistant.explain", "SCOPE_knowledge.membership.read"))
                        .requestMatchers(HttpMethod.POST, AssistantReadApi.CALCULATE).access(
                                AllAuthoritiesAuthorizationManager.hasAllAuthorities(
                                        "SCOPE_assistant.calculate", "SCOPE_knowledge.membership.read"))
                        .requestMatchers(HttpMethod.POST, AssistantReadApi.ANSWER, AssistantReadApi.ANSWER_STREAM).access(
                                AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.explain",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.search.read", "SCOPE_knowledge.assistant.context"))
                        .requestMatchers(HttpMethod.POST, AssistantReadApi.ANSWER_TOOLS).access(
                                AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.explain", "SCOPE_assistant.tools.read"))
                        .requestMatchers(HttpMethod.POST, AssistantDraftCandidateApi.PATH).access(
                                AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_production.draft.write", AssistantModel.EXTERNAL_SCOPE))
                        .requestMatchers(HttpMethod.GET, AssistantHistoryApi.SESSIONS, AssistantHistoryApi.DETAILS, AssistantHistoryApi.MEMORY).access(
                                AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.read",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .requestMatchers(HttpMethod.GET, AssistantPersonalMemoryApi.PATH, AssistantPersonalMemoryApi.SETTINGS,
                                AssistantPersonalMemoryApi.CANDIDATES).access(
                                AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.read",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .requestMatchers(HttpMethod.PUT, AssistantPersonalMemoryApi.DETAILS, AssistantPersonalMemoryApi.SETTINGS,
                                AssistantPersonalMemoryApi.CANDIDATE).access(
                                AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.write",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .requestMatchers(HttpMethod.DELETE, AssistantPersonalMemoryApi.DETAILS).access(
                                AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.write",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .requestMatchers(HttpMethod.GET, AssistantTeamMemoryApi.PATH).access(
                                AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.read",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .requestMatchers(HttpMethod.PUT, AssistantTeamMemoryApi.DETAIL).access(
                                AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.read", "SCOPE_assistant.history.write",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .requestMatchers(HttpMethod.DELETE, AssistantTeamMemoryApi.DETAIL).access(
                                AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.write",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .requestMatchers(HttpMethod.GET, AssistantProductionGapApi.PATH).access(
                                AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.read",
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history", "SCOPE_production.draft.write"))
                        .requestMatchers(HttpMethod.PUT, AssistantHistoryApi.DETAILS, AssistantSessionWriteApi.LABEL, AssistantHistoryApi.MEMORY)
                        .access(AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.write",
                                "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .requestMatchers(HttpMethod.POST, AssistantSessionWriteApi.ARCHIVE, AssistantTurnApi.CANCEL)
                        .access(AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.write",
                                "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .requestMatchers(HttpMethod.PUT, AssistantTurnApi.PATH, AssistantTurnApi.STREAM)
                        .access(AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.write",
                                "SCOPE_assistant.explain", "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history",
                                "SCOPE_knowledge.search.read", "SCOPE_knowledge.assistant.context"))
                        .requestMatchers(HttpMethod.GET, AssistantTaskApi.CAPABILITIES, AssistantTaskApi.PATH)
                        .access(AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.read",
                                "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history", "SCOPE_knowledge.assistant.context"))
                        .requestMatchers(HttpMethod.PUT, AssistantTaskApi.PATH)
                        .access(AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.read", "SCOPE_assistant.history.write",
                                "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history", "SCOPE_knowledge.assistant.context"))
                        .requestMatchers(HttpMethod.POST, AssistantTaskApi.CANCEL)
                        .access(AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.write",
                                "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history"))
                        .requestMatchers(HttpMethod.POST, AssistantTaskApi.COMMAND)
                        .access(AllAuthoritiesAuthorizationManager.hasAllAuthorities("SCOPE_assistant.history.read", "SCOPE_assistant.history.write",
                                "SCOPE_knowledge.membership.read", "SCOPE_knowledge.assistant.history", "SCOPE_knowledge.assistant.context",
                                "SCOPE_assistant.tools.read", "SCOPE_assistant.explain"))
                        .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))
                .build();
    }
}
