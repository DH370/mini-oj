package com.example.minioj.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitFilterTest {

    @Test
    void blocksRepeatedLoginAttemptsAndSeparatesByIp() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(true, 2, 2);

        assertThat(call(filter, "POST", "/login", "10.0.0.1")).isEqualTo(200);
        assertThat(call(filter, "POST", "/login", "10.0.0.1")).isEqualTo(200);
        MockHttpServletResponse blocked = request(filter, "POST", "/login", "10.0.0.1");
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getContentAsString()).contains("请求过于频繁");

        assertThat(call(filter, "POST", "/login", "10.0.0.2")).isEqualTo(200);
        assertThat(call(filter, "GET", "/login", "10.0.0.1")).isEqualTo(200);
    }

    @Test
    void blocksRepeatedRegisterAttempts() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(true, 10, 1);

        assertThat(call(filter, "POST", "/register", "10.0.0.3")).isEqualTo(200);
        assertThat(call(filter, "POST", "/register", "10.0.0.3")).isEqualTo(429);
    }

    @Test
    void disabledFilterNeverBlocks() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(false, 1, 1);

        assertThat(call(filter, "POST", "/login", "10.0.0.4")).isEqualTo(200);
        assertThat(call(filter, "POST", "/login", "10.0.0.4")).isEqualTo(200);
    }

    @Test
    void windowResetsAfterWindowDuration() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(true, 1, 1, 150L);

        assertThat(call(filter, "POST", "/login", "10.0.0.5")).isEqualTo(200);
        assertThat(call(filter, "POST", "/login", "10.0.0.5")).isEqualTo(429);
        Thread.sleep(220);
        assertThat(call(filter, "POST", "/login", "10.0.0.5")).isEqualTo(200);
    }

    @Test
    void contextPathPrefixIsIgnoredWhenMatchingPaths() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(true, 1, 1);

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/oj/login");
        req.setContextPath("/oj");
        req.setServletPath("/login");
        req.setRemoteAddr("10.0.0.6");
        MockHttpServletResponse r1 = new MockHttpServletResponse();
        filter.doFilter(req, r1, (q, s) -> { });
        assertThat(r1.getStatus()).isEqualTo(200);

        MockHttpServletRequest req2 = new MockHttpServletRequest("POST", "/oj/login");
        req2.setContextPath("/oj");
        req2.setServletPath("/login");
        req2.setRemoteAddr("10.0.0.6");
        MockHttpServletResponse r2 = new MockHttpServletResponse();
        filter.doFilter(req2, r2, (q, s) -> { });
        assertThat(r2.getStatus()).isEqualTo(429);
    }

    private static MockHttpServletResponse request(RateLimitFilter filter, String method, String path, String ip)
            throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest(method, path);
        req.setRemoteAddr(ip);
        MockHttpServletResponse resp = new MockHttpServletResponse();
        filter.doFilter(req, resp, (request, response) -> {
        });
        return resp;
    }

    private static int call(RateLimitFilter filter, String method, String path, String ip) throws Exception {
        return request(filter, method, path, ip).getStatus();
    }
}
