package bizatlas;

import bizatlas.common.ApiError;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.http.*;
import org.springframework.security.authentication.*;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.*;

/** 同源会话保持口令和权限读取独立。角色每次由数据库重新判断。 */
@Configuration
class SessionSecurity {
    @Bean PasswordEncoder passwords() { return new BCryptPasswordEncoder(); }
    @Bean HttpSessionSecurityContextRepository sessionRepository() { return new HttpSessionSecurityContextRepository(); }
    @Bean HttpSessionCsrfTokenRepository csrfRepository() { return new HttpSessionCsrfTokenRepository(); }

    @Bean AuthenticationManager authenticate(AtlasMapper mapper, PasswordEncoder encoder) {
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

@RestController
@RequestMapping("/api/v1")
class SessionApi {
    private final AuthenticationManager manager;
    private final HttpSessionSecurityContextRepository sessions;
    private final HttpSessionCsrfTokenRepository csrf;
    private final PolicyFence access;
    private final JsonNode contract;

    SessionApi(AuthenticationManager manager, HttpSessionSecurityContextRepository sessions,
               HttpSessionCsrfTokenRepository csrf, PolicyFence access, ObjectMapper json) throws IOException {
        this.manager = manager;
        this.sessions = sessions;
        this.csrf = csrf;
        this.access = access;
        try (var input = new ClassPathResource("contract/openapi.draft.json").getInputStream()) {
            var definitions = (ObjectNode) json.readTree(input);
            var paths = (ObjectNode) definitions.get("paths");
            for (var path : List.copyOf(paths.properties())) {
                var methods = (ObjectNode) path.getValue();
                for (var operation : List.copyOf(methods.properties())) {
                    var definition = operation.getValue();
                    if (!"0.1".equals(definition.path("x-mvp").asText("")) && !definition.path("x-implemented").asBoolean()) {
                        methods.remove(operation.getKey());
                    }
                }
                if (methods.isEmpty()) paths.remove(path.getKey());
            }
            contract = definitions;
        }
    }

    record Login(String username, String password) {}

    /** 客户端在登录前取得令牌，后续有副作用的请求使用相同会话。 */
    @GetMapping("/session/csrf")
    Map<String, String> csrf(CsrfToken token) {
        return Map.of("token", token.getToken(), "headerName", token.getHeaderName());
    }

    /** 成功登录后旋转会话 ID 和 CSRF 令牌，防止固定会话复用。 */
    @PostMapping("/session")
    Map<String, Object> login(@RequestBody Login body, HttpServletRequest request, HttpServletResponse response) {
        if (body.username() == null || body.username().isBlank() || body.username().length() > 191
                || body.password() == null || body.password().isEmpty() || body.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw ApiError.invalid("请提供有效的登录名和口令");
        }
        Authentication auth;
        try {
            auth = manager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(body.username(), body.password()));
        } catch (AuthenticationException error) {
            throw ApiError.problem(ApiError.Code.INVALID_CREDENTIALS);
        }
        var profile = access.session(auth.getName());
        request.getSession(true);
        request.changeSessionId();
        csrf.saveToken(null, request, response);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
        sessions.saveContext(context, request, response);
        return profile;
    }

    @GetMapping("/session")
    Map<String, Object> session(Authentication auth) { return access.session(auth.getName()); }

    @DeleteMapping("/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(Authentication auth, HttpServletRequest request, HttpServletResponse response) {
        new SecurityContextLogoutHandler().logout(request, response, auth);
    }

    /** 以仓库评审版为 HTTP 契约，避免运行时另生成冲突的响应模型。 */
    @GetMapping(value = "/openapi.json", produces = MediaType.APPLICATION_JSON_VALUE)
    JsonNode contract() { return contract; }
}
