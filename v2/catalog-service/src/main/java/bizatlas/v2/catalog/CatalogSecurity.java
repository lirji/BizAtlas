package bizatlas.v2.catalog;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import bizatlas.v2.contracts.directory.ReferenceDirectoryAccess;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/** 直接调用目录服务也须通过发行者与同一用途校验。 */
@Configuration(proxyBeanMethods = false)
@Import(ReferenceDirectoryAccess.class)
class CatalogSecurity {
    @Bean
    SecurityFilterChain access(HttpSecurity http) throws Exception {
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(request -> request
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/readiness").permitAll()
                        .requestMatchers(HttpMethod.GET, "/internal/v2/openapi").hasAuthority("SCOPE_openapi.read")
                        .requestMatchers(HttpMethod.GET, "/api/v2/catalog/**").hasAuthority("SCOPE_catalog.read")
                        .requestMatchers(HttpMethod.GET, "/internal/v2/catalog/reference/**").hasAuthority("SCOPE_catalog.read")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))
                .build();
    }
}
