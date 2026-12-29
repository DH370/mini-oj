package com.example.minioj.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitFilter extends OncePerRequestFilter {

    private static final long WINDOW_MS = 60_000L;

    private final boolean enabled;
    private final int loginPerMinute;
    private final int registerPerMinute;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    public RateLimitFilter(@Value("${oj.rate-limit.enabled:true}") boolean enabled,
                           @Value("${oj.rate-limit.login-per-minute:10}") int loginPerMinute,
                           @Value("${oj.rate-limit.register-per-minute:5}") int registerPerMinute) {
        this.enabled = enabled;
        this.loginPerMinute = loginPerMinute;
        this.registerPerMinute = registerPerMinute;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (!enabled || !"POST".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }
        String path = request.getRequestURI();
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

    private boolean allow(String key, int limit) {
        long now = System.currentTimeMillis();
        Window window = windows.computeIfAbsent(key, k -> new Window(now));
        synchronized (window) {
            if (now - window.startMs >= WINDOW_MS) {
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
