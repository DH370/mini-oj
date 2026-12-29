package com.example.minioj.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Per-instance login/register rate limiter. Added to the Spring Security chain AFTER CsrfFilter
 * (servlet container auto-registration is disabled in SecurityConfig) so CSRF-rejected POSTs do not
 * consume login quota. When deployed behind a reverse proxy, enable server.forward-headers-strategy
 * and block direct access to the app port so getRemoteAddr() reflects real client IPs.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private final boolean enabled;
    private final int loginPerMinute;
    private final int registerPerMinute;
    private final long windowMs;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final AtomicLong accessCounter = new AtomicLong();

    public RateLimitFilter(boolean enabled, int loginPerMinute, int registerPerMinute) {
        this(enabled, loginPerMinute, registerPerMinute, 60_000L);
    }

    @Autowired
    public RateLimitFilter(@Value("${oj.rate-limit.enabled:true}") boolean enabled,
                           @Value("${oj.rate-limit.login-per-minute:10}") int loginPerMinute,
                           @Value("${oj.rate-limit.register-per-minute:5}") int registerPerMinute,
                           @Value("${oj.rate-limit.window-ms:60000}") long windowMs) {
        this.enabled = enabled;
        this.loginPerMinute = loginPerMinute;
        this.registerPerMinute = registerPerMinute;
        this.windowMs = Math.max(50L, windowMs);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (!enabled || !"POST".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }
        String path = pathWithoutContext(request);
        int limit;
        if ("/login".equals(path)) {
            limit = loginPerMinute;
        } else if ("/register".equals(path)) {
            limit = registerPerMinute;
        } else {
            filterChain.doFilter(request, response);
            return;
        }
        if (limit > 0 && !allow(request.getRemoteAddr() + "|" + path, limit)) {
            response.setStatus(429);
            response.setCharacterEncoding("UTF-8");
            response.setContentType("text/plain;charset=UTF-8");
            response.getWriter().write("请求过于频繁，请稍后再试");
            return;
        }
        filterChain.doFilter(request, response);
    }

    private String pathWithoutContext(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String ctx = request.getContextPath();
        if (ctx != null && !ctx.isEmpty() && uri.startsWith(ctx)) {
            return uri.substring(ctx.length());
        }
        return uri;
    }

    private boolean allow(String key, int limit) {
        long now = System.currentTimeMillis();
        if (accessCounter.incrementAndGet() % 256 == 0) {
            windows.entrySet().removeIf(e -> now - e.getValue().startMs >= windowMs);
        }
        Window window = windows.computeIfAbsent(key, k -> new Window(now));
        synchronized (window) {
            if (now - window.startMs >= windowMs) {
                window.startMs = now;
                window.count = 0;
            }
            if (window.count >= limit) {
                return false;
            }
            window.count++;
            return true;
        }
    }

    private static final class Window {
        private long startMs;
        private int count;

        private Window(long startMs) {
            this.startMs = startMs;
        }
    }
}
