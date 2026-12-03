package bizatlas.v2.resources;

import java.net.URI;
import java.nio.file.Path;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.ObjectMapper;

import static org.springframework.security.authorization.AuthorityAuthorizationManager.hasAuthority;

/** 独立授权资源服务使用同一内容存储，并把知识授权留在权威服务。 */
@SpringBootApplication
class ResourceRuntime {
    @Bean
    StorageProvider referenceStorage() throws Exception {
        return ReferenceResource.provider();
    }

    @Bean
    ResourceAccess referenceAccess(ObjectMapper json, @Value("${bizatlas.resources.authority}") URI endpoint) {
        return new ResourceAccess(endpoint, json);
    }

    @Bean
    ReferenceAssets referenceAssets(ObjectMapper json, @Value("${bizatlas.resources.manifest}") Path manifest,
                                    @Value("${bizatlas.resources.manifest-sha256}") String sha) throws Exception {
        return new ReferenceAssets(manifest, sha, json);
    }

    @Bean
    SecurityFilterChain resourceSecurity(HttpSecurity http) throws Exception {
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(request -> request
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/readiness").permitAll()
                        .requestMatchers(HttpMethod.GET, "/internal/v2/openapi").hasAuthority("SCOPE_openapi.read")
                        .requestMatchers(HttpMethod.GET, ResourceApi.PATH).access(AuthorizationManagers.allOf(
                                hasAuthority("SCOPE_resource.reference.read"), hasAuthority("SCOPE_knowledge.membership.read")))
                        .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))
                .build();
    }
}
