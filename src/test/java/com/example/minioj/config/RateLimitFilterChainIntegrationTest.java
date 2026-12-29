package com.example.minioj.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "oj.rate-limit.enabled=true",
        "oj.rate-limit.login-per-minute=3",
        "oj.rate-limit.register-per-minute=5"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RateLimitFilterChainIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void csrfRejectedPostsDoNotConsumeQuotaAndFilterRunsExactlyOnce() throws Exception {
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/login").param("username", "nobody").param("password", "wrong"))
                    .andExpect(status().isForbidden());
        }

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/login").with(csrf()).param("username", "nobody").param("password", "wrong"))
                    .andExpect(status().isFound());
        }

        mockMvc.perform(post("/login").with(csrf()).param("username", "nobody").param("password", "wrong"))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("请求过于频繁")));
    }
}
