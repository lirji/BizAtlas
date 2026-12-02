package bizatlas.identity;

import java.io.IOException;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.*;
import org.springframework.security.authentication.*;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.*;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import bizatlas.common.ApiError;

/** 同源会话保持口令和权限读取独立。角色每次由数据库重新判断。 */
@Configuration
class SessionSecurity {
    @Bean PasswordEncoder passwords() { return new BCryptPasswordEncoder(); }
    @Bean HttpSessionSecurityContextRepository sessionRepository() { return new HttpSessionSecurityContextRepository(); }
    @Bean HttpSessionCsrfTokenRepository csrfRepository() { return new HttpSessionCsrfTokenRepository(); }

    @Bean AuthenticationManager authenticate(IdentityMapper mapper, PasswordEncoder encoder) {
        UserDetailsService users = name -> {
            var row = mapper.account(name);
            if (row == null || row.get("passwordHash") == null) throw new UsernameNotFoundException("Unknown account");
            return User.withUsername(name).password((String) row.get("passwordHash"))
                    .authorities("SESSION_USER").disabled(!"ACTIVE".equals(row.get("status"))).build();
        };
        var provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(encoder);
        return new ProviderManager(provider);
    }

    @Bean SecurityFilterChain filterChain(HttpSecurity http, HttpSessionSecurityContextRepository sessions,
                                          HttpSessionCsrfTokenRepository csrf, ObjectMapper json) throws Exception {
        // 使用框架 CSRF 机制并显式保存控制器创建的安全上下文。
        http.securityContext(c -> c.securityContextRepository(sessions));
        http.csrf(c -> c.csrfTokenRepository(csrf));
        http.requestCache(c -> c.disable());
        http.logout(c -> c.disable());
        http.authorizeHttpRequests(r -> r
                .requestMatchers("/actuator/health", "/actuator/health/**", "/api/v1/session/csrf", "/api/v1/openapi.json").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/session").permitAll()
                .anyRequest().authenticated());
        http.exceptionHandling(e -> e
                .authenticationEntryPoint((q, s, x) -> writeError(q, s, ApiError.problem(ApiError.Code.AUTH_REQUIRED), json))
                .accessDeniedHandler((q, s, x) -> writeError(q, s, ApiError.problem(x instanceof CsrfException
                        ? ApiError.Code.CSRF_REQUIRED : ApiError.Code.ACCESS_DENIED), json)));
        return http.build();
    }

    private static void writeError(HttpServletRequest request, HttpServletResponse response,
                                   ApiError.Problem problem, ObjectMapper json) throws IOException {
        response.setStatus(problem.status().value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        json.writeValue(response.getOutputStream(), ApiError.payload(request, problem));
    }

    @Bean OncePerRequestFilter traceFilter() {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res,
                                            jakarta.servlet.FilterChain chain) throws jakarta.servlet.ServletException, IOException {
                String trace = UUID.randomUUID().toString();
                req.setAttribute("traceId", trace);
                res.setHeader("X-Trace-Id", trace);
                res.setHeader("Cache-Control", "no-store");
                try (var ignored = MDC.putCloseable("traceId", trace)) {
                    chain.doFilter(req, res);
                }
            }
        };
    }
}
