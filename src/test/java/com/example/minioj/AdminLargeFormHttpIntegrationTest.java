package com.example.minioj;

import com.example.minioj.config.DataInitializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AdminLargeFormHttpIntegrationTest {

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataInitializer dataInitializer;

    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final Map<String, String> cookies = new HashMap<>();

    @BeforeEach
    void ensureAdmin() {
        cookies.clear();
        dataInitializer.run();
    }

    @Test
    void formAboveTomcatDefault2MbStillParsesFieldsAndCsrf() throws Exception {
        String loginHtml = get("/login");
        String loginCsrf = extractCsrf(loginHtml);
        String loginBody = form(Map.of("username", "admin", "password", "admin123", "_csrf", loginCsrf));
        post("/login", loginBody, null);

        String newHtml = get("/admin/problems/new");
        String csrf = extractCsrf(newHtml);
        assertThat(csrf).isNotBlank();

        int beforeCount = countProblems();
        String bigInput = "x".repeat(2_500_000);
        // Omit firstExpectedOutput so business validation rejects and rolls back with no DB write.
        Map<String, String> params = new LinkedHashMap<>();
        params.put("title", "BigFormProbe");
        params.put("description", "probe");
        params.put("difficulty", "EASY");
        params.put("timeLimitMs", "1000");
        params.put("memoryLimitMb", "256");
        params.put("_csrf", csrf);
        params.put("firstInput", bigInput);

        HttpResponse<String> resp = post("/admin/problems", form(params), null);
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).contains("至少需要 1 个测试点");
        assertThat(resp.body()).doesNotContain("标题不能为空");
        assertThat(countProblems()).isEqualTo(beforeCount);
    }

    private int countProblems() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM problems", Integer.class);
        return n == null ? 0 : n;
    }

    private String get(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Cookie", cookieHeader())
                .GET()
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        captureCookies(resp);
        return resp.body();
    }

    private HttpResponse<String> post(String path, String body, String csrfHeader) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Cookie", cookieHeader())
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (csrfHeader != null) {
            b.header("X-CSRF-TOKEN", csrfHeader);
        }
        HttpResponse<String> resp = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        captureCookies(resp);
        return resp;
    }

    private void captureCookies(HttpResponse<?> resp) {
        for (String sc : resp.headers().allValues("Set-Cookie")) {
            String pair = sc.split(";", 2)[0];
            int eq = pair.indexOf('=');
            if (eq > 0) {
                cookies.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
        }
    }

    private String cookieHeader() {
        StringBuilder sb = new StringBuilder();
        cookies.forEach((k, v) -> {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(k).append('=').append(v);
        });
        return sb.toString();
    }

    private static String form(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        params.forEach((k, v) -> {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(URLEncoder.encode(k, StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(v, StandardCharsets.UTF_8));
        });
        return sb.toString();
    }

    private static String extractCsrf(String html) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"").matcher(html);
        return m.find() ? m.group(1) : "";
    }
}
