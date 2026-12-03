package bizatlas.identity;

import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.bind.annotation.*;

import bizatlas.common.ApiError;

/** 接收同源会话请求并在登录成功后轮换授权凭据。 */
@RestController
@RequestMapping("/api/v1")
class SessionApi {
    private final AuthenticationManager manager;
    private final HttpSessionSecurityContextRepository sessions;
    private final HttpSessionCsrfTokenRepository csrf;
    private final PolicyFence access;
    SessionApi(AuthenticationManager manager, HttpSessionSecurityContextRepository sessions,
               HttpSessionCsrfTokenRepository csrf, PolicyFence access) {
        this.manager = manager;
        this.sessions = sessions;
        this.csrf = csrf;
        this.access = access;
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
            throw ApiError.invalid(AuthErrorCode.INVALID_LOGIN_INPUT);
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
}
