package bizatlas.v2.authority.interfaces;

import bizatlas.v2.authority.application.VerifyMembership;
import bizatlas.v2.authority.domain.ExactKnowledge;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 仅交付一个精确知识是否属于当前可见发行的核对回执。 */
@RestController
class AuthorityApi {
    private static final String ROOT = "/api/v2/knowledge/reference/releases";
    private final VerifyMembership useCase;
    private final IdentityBindings identities;

    AuthorityApi(VerifyMembership useCase, IdentityBindings identities) {
        this.useCase = useCase;
        this.identities = identities;
    }

    /** 分别验证身份映射、当前空间权和精确成员。 */
    @GetMapping(ROOT + "/{sequence}/membership/{id}/{version}")
    ExactKnowledge check(@AuthenticationPrincipal Jwt user, @PathVariable String sequence, @PathVariable String id,
                         @PathVariable String version) {
        String subject = user.getSubject();
        String login = subject == null ? null : identities.subjects().get(subject);
        if (login == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        ExactKnowledge reference;
        try {
            reference = ExactKnowledge.parse(sequence, id, version);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, invalid.getMessage());
        }
        return switch (useCase.verify(login, reference)) {
            case MEMBER -> reference;
            case ABSENT -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            case FORBIDDEN -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            case UNAVAILABLE -> throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        };
    }

    /** 权威库失联时不给出任何可当作成员确认使用的响应。 */
    @ExceptionHandler({DataAccessException.class, CannotCreateTransactionException.class})
    ResponseEntity<Void> authorityUnavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }

    @Configuration(proxyBeanMethods = false)
    static class Security {
        @Bean
        SecurityFilterChain authorityAccess(HttpSecurity http) throws Exception {
            return http.csrf(csrf -> csrf.disable())
                    .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                    .authorizeHttpRequests(request -> request
                            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                            .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/readiness").permitAll()
                            .requestMatchers(HttpMethod.GET, ROOT + "/**").hasAuthority("SCOPE_knowledge.membership.read")
                            .anyRequest().denyAll())
                    .oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults()))
                    .build();
        }
    }
}
