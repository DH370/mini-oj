package com.example.minioj;

import com.example.minioj.config.DataInitializer;
import com.example.minioj.user.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataInitializer dataInitializer;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM submission_cases");
        jdbc.update("DELETE FROM submissions");
        jdbc.update("DELETE FROM test_cases");
        jdbc.update("DELETE FROM problems");
        jdbc.update("DELETE FROM users");
        dataInitializer.run();
    }

    private MockHttpSession login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/login")
                        .param("username", username)
                        .param("password", password)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
        assertThat(session).isNotNull();
        return session;
    }

    private void registerAlice() throws Exception {
        mockMvc.perform(post("/register")
                        .param("username", "alice")
                        .param("password", "secret1")
                        .param("confirmPassword", "secret1")
                        .with(csrf()))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    void registerThenLoginSucceeds() throws Exception {
        mockMvc.perform(post("/register")
                        .param("username", "alice")
                        .param("password", "secret1")
                        .param("confirmPassword", "secret1")
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?registered"));

        Map<String, Object> row = jdbc.queryForMap("SELECT password_hash, role FROM users WHERE username = 'alice'");
        assertThat((String) row.get("password_hash")).startsWith("$2");
        assertThat(row.get("role")).isEqualTo("USER");

        MockHttpSession session = login("alice", "secret1");
        mockMvc.perform(get("/api/anything").session(session))
                .andExpect(status().isNotFound());
    }

    @Test
    void registerRejectsInvalidInput() throws Exception {
        mockMvc.perform(post("/register")
                        .param("username", "ab")
                        .param("password", "secret1")
                        .param("confirmPassword", "secret1")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(view().name("register"))
                .andExpect(content().string(containsString("用户名需为 3–20 位字母、数字或下划线")));

        mockMvc.perform(post("/register")
                        .param("username", "alice")
                        .param("password", "123")
                        .param("confirmPassword", "123")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("密码长度需为 6–50 位")));

        mockMvc.perform(post("/register")
                        .param("username", "alice")
                        .param("password", "secret1")
                        .param("confirmPassword", "secret2")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("两次输入的密码不一致")));

        assertThat(userMapper.findByUsername("alice")).isNull();

        registerAlice();
        mockMvc.perform(post("/register")
                        .param("username", "alice")
                        .param("password", "secret1")
                        .param("confirmPassword", "secret1")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("用户名已存在")));
    }

    @Test
    void seededAdminLogsInAndIsAdmin() throws Exception {
        Map<String, Object> row = jdbc.queryForMap("SELECT password_hash, role FROM users WHERE username = 'admin'");
        assertThat(row.get("role")).isEqualTo("ADMIN");
        assertThat(passwordEncoder.matches("admin123", (String) row.get("password_hash"))).isTrue();

        dataInitializer.run();
        Integer adminCount = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE username = 'admin'", Integer.class);
        assertThat(adminCount).isEqualTo(1);

        MockHttpSession admin = login("admin", "admin123");
        mockMvc.perform(get("/admin/problems").session(admin))
                .andExpect(status().isOk());
    }

    @Test
    void userCannotAccessAdminButAnonymousIsRedirected() throws Exception {
        registerAlice();
        MockHttpSession user = login("alice", "secret1");

        mockMvc.perform(get("/admin/problems").session(user))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/admin/problems"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login"));

        mockMvc.perform(get("/login")).andExpect(status().isOk());
        mockMvc.perform(get("/register")).andExpect(status().isOk());
    }

    @Test
    void protectedPageRequiresLoginAndLogoutWorks() throws Exception {
        mockMvc.perform(get("/api/anything"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(containsString("未登录或会话已过期")));

        registerAlice();
        MockHttpSession session = login("alice", "secret1");
        mockMvc.perform(post("/logout").session(session).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?logout"));
    }

    @Test
    void loginPageShowsExpiredNotice() throws Exception {
        mockMvc.perform(get("/login").param("expired", ""))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("登录已过期，请重新登录")));
    }
}
