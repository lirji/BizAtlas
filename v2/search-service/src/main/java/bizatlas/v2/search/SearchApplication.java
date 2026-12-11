package bizatlas.v2.search;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AllAuthoritiesAuthorizationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.ObjectMapper;

import bizatlas.v2.contracts.GovernanceBatchConsumer;

/** 独立启动参考目录的召回服务，精确知识版本仍由业务权威查询。 */
@SpringBootApplication
public class SearchApplication {
    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            if (SemanticEmbeddingCommand.NAME.equals(args[0])) {
                SemanticEmbeddingCommand.run(System.getenv());
                return;
            }
            if (SemanticEmbeddingCommand.QUERY_NAME.equals(args[0])) {
                SemanticEmbeddingCommand.query(System.getenv());
                return;
            }
            var operation = switch (args[0]) {
                case "consume-publication" -> PublicationProjection.Operation.PUBLISH;
                case "consume-withdrawal" -> PublicationProjection.Operation.WITHDRAW;
                default -> null;
            };
            if (operation != null) {
                int polls = GovernanceBatchConsumer.limit(args);
                var json = new ObjectMapper();
                // 维护命令以标准输出提供既有计数及可选的机器可读批次回执。
                var output = System.out;
                output.println(new PublicationProjection(json).consume(operation, polls, receipt -> {
                    if (polls > 1) {
                        output.println(json.writeValueAsString(receipt));
                    }
                }));
                return;
            }
        }
        SpringApplication.run(SearchApplication.class, args);
    }

    /** 复用参考目录用途签发的 scope，使用端无法通过请求头扩大权限。 */
    @Bean
    SecurityFilterChain searchAccess(HttpSecurity http) throws Exception {
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(request -> request
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/readiness").permitAll()
                        .requestMatchers(HttpMethod.GET, "/internal/v2/openapi").hasAuthority("SCOPE_openapi.read")
                        .requestMatchers(HttpMethod.GET, PublishedKnowledgeSearchApi.PATH, PublishedKnowledgeSearchApi.PAGE,
                                PublishedKnowledgeSearchApi.MEMORY_PATH).access(
                                AllAuthoritiesAuthorizationManager.hasAllAuthorities(
                                        "SCOPE_knowledge.membership.read", "SCOPE_knowledge.search.read"))
                        .requestMatchers(HttpMethod.GET, "/api/v2/search/reference/**").hasAuthority("SCOPE_catalog.read")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))
                .build();
    }
}
