package com.familywealth.auth.security;

import com.familywealth.config.AppProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Fixed-window rate limits per client IP: a strict one for the unauthenticated auth endpoints (login,
 * register, forgot/reset password) and a generous one for the whole API. The client IP is the real one
 * only because forwarded headers are resolved by Tomcat ({@code server.forward-headers-strategy=native}),
 * which trusts X-Forwarded-For only from private-network proxies. In-memory: adequate for a single
 * instance; use a shared store (e.g. Redis) when running several.
 */
@Component
public class AuthRateLimitFilter extends OncePerRequestFilter {
    private static final int DEFAULT_API_LIMIT = 600;
    private final int authLimit;
    private final int apiLimit;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public AuthRateLimitFilter(AppProperties props) {
        this.authLimit = props.security().authRateLimitPerMinute();
        Integer api = props.security().apiRateLimitPerMinute();
        this.apiLimit = api == null || api <= 0 ? DEFAULT_API_LIMIT : api;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long minute = System.currentTimeMillis() / 60_000;
        String ip = request.getRemoteAddr();
        String p = request.getRequestURI();
        boolean authAttempt = "POST".equals(request.getMethod()) && p.startsWith("/api/v1/auth/") && !p.endsWith("/refresh") && !p.endsWith("/logout");
        if ((authAttempt && exceeded(ip + "|" + p, authLimit, minute)) || exceeded(ip + "|*", apiLimit, minute)) {
            response.setStatus(429);
            response.setContentType("application/json");
            response.setHeader("Retry-After", "60");
            response.getWriter().write("{\"status\":429,\"code\":\"RATE_LIMITED\",\"message\":\"Too many requests. Try again in a minute.\"}");
            return;
        }
        if (windows.size() > 20_000) windows.entrySet().removeIf(e -> e.getValue().minute != minute);
        chain.doFilter(request, response);
    }

    private boolean exceeded(String key, int limit, long minute) {
        Window w = windows.compute(key, (k, old) -> old == null || old.minute != minute ? new Window(minute) : old);
        return w.count.incrementAndGet() > limit;
    }

    private static final class Window {
        final long minute;
        final AtomicInteger count = new AtomicInteger();
        Window(long minute) { this.minute = minute; }
    }
}
