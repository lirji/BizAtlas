package bizatlas.v2.graph;

import bizatlas.contract.error.ValidationException;

import java.nio.file.Path;

import jakarta.servlet.DispatcherType;
import org.neo4j.driver.Driver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.ObjectMapper;

/** 独立图谱读取进程加载经审批的精确快照，同时对每次查询复核权威权限。 */
@SpringBootApplication
class GraphRuntime {
    @Bean
    Driver graphDriver() {
        return GraphProjection.newDriver();
    }

    @Bean
    ProjectionAccess graphAccess(ObjectMapper json) {
        return new ProjectionAccess(json);
    }

    @Bean
    ReferenceGraph referenceGraph(ObjectMapper json, @Value("${bizatlas.graph.snapshot}") Path path,
                                  @Value("${bizatlas.graph.expected-sha256}") String expected) throws Exception {
        var graph = ReferenceGraph.read(path, json);
        if (!graph.graphSha256().equals(expected)) {
            throw new ValidationException(GraphErrorCode.SNAPSHOT_DIGEST_MISMATCH);
        }
        return graph;
    }

    @Bean
    SecurityFilterChain graphSecurity(HttpSecurity http) throws Exception {
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(request -> request
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/readiness").permitAll()
                        .requestMatchers(HttpMethod.GET, "/internal/v2/openapi").hasAuthority("SCOPE_openapi.read")
                        .requestMatchers(HttpMethod.GET, GraphApi.PATH).hasAuthority("SCOPE_knowledge.membership.read")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))
                .build();
    }
}
