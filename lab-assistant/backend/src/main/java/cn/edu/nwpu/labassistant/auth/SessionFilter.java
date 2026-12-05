package cn.edu.nwpu.labassistant.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class SessionFilter extends OncePerRequestFilter {

    public static final String NO_SESSION_MESSAGE = "未登录或登录已过期";

    private static final String BEARER_PREFIX = "Bearer ";
    private static final Set<String> WHITELIST = Set.of("/api/health", "/api/auth/login");

    private final AuthService authService;

    public SessionFilter(AuthService authService) {
        this.authService = authService;
    }

    public static String bearerToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null) {
            return null;
        }
        if (header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            String token = header.substring(BEARER_PREFIX.length()).trim();
            return token.isEmpty() ? null : token;
        }
        return null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        CurrentUserHolder.clear();
        try {
            String path = requestPath(request);
            if (!isApi(path) || WHITELIST.contains(path)) {
                filterChain.doFilter(request, response);
                return;
            }
            CurrentUser user = authService.resolve(bearerToken(request));
            if (user == null) {
                writeUnauthenticated(response);
                return;
            }
            CurrentUserHolder.set(user);
            filterChain.doFilter(request, response);
        } finally {
            CurrentUserHolder.clear();
        }
    }

    private static boolean isApi(String path) {
        return "/api".equals(path) || path.startsWith("/api/");
    }

    private static String requestPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        if (uri.length() > 1 && uri.endsWith("/")) {
            uri = uri.substring(0, uri.length() - 1);
        }
        return uri.isEmpty() ? "/" : uri;
    }

    private static void writeUnauthenticated(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(
                "{\"code\":\"UNAUTHENTICATED\",\"message\":\"" + NO_SESSION_MESSAGE + "\"}");
    }
}
