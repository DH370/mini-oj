package com.example.minioj;

import com.example.minioj.config.DataInitializer;
import com.example.minioj.problem.Difficulty;
import com.example.minioj.problem.Problem;
import com.example.minioj.problem.ProblemMapper;
import com.example.minioj.submission.Submission;
import com.example.minioj.submission.SubmissionService;
import com.example.minioj.submission.SubmissionStatus;
import com.example.minioj.user.Role;
import com.example.minioj.user.User;
import com.example.minioj.user.UserMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SubmissionApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataInitializer dataInitializer;
    @Autowired
    private ProblemMapper problemMapper;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private SubmissionService submissionService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    private com.example.minioj.judge.JudgeProperties judgeProperties;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM submission_cases");
        jdbc.update("DELETE FROM submissions");
        jdbc.update("DELETE FROM test_cases");
        jdbc.update("DELETE FROM problems");
        jdbc.update("DELETE FROM users");
        dataInitializer.run();
    }

    @Test
    void chineseErrorReasonIsReturnedInJsonMessage() throws Exception {
        MockHttpSession alice = createUserAndLogin("alice");
        long problemId = problemIdByTitle("A+B Problem");

        mockMvc.perform(post("/api/submissions").session(alice).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(problemId, "JAVA", "x".repeat(65537))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("代码长度不能超过 65536 字符"));

        mockMvc.perform(post("/api/submissions").session(alice).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(problemId, "CPP", "int main(){}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("不支持的语言"));

        mockMvc.perform(post("/api/submissions").session(alice).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(problemId, "JAVA", "")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("必填参数缺失或格式不正确"));

        mockMvc.perform(post("/api/submissions").session(alice).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(99999999L, "JAVA", "public class Main{}")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("题目不存在"));
    }

    @Test
    void csrfFailureOnSubmitApiReturnsChineseJsonMessage() throws Exception {
        MockHttpSession alice = createUserAndLogin("alice");
        long problemId = problemIdByTitle("A+B Problem");

        mockMvc.perform(post("/api/submissions").session(alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(problemId, "JAVA", "class Main{}")))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").value("页面已过期或 CSRF 校验失败，请刷新后重试"));
    }

    @Test
    void submissionRateAndQueueLimitsReturnTooManyRequests() throws Exception {
        MockHttpSession alice = createUserAndLogin("alice");
        long problemId = problemIdByTitle("A+B Problem");
        int originalRate = judgeProperties.getSubmissionRatePerMinute();
        int originalQueue = judgeProperties.getMaxQueuedPerUser();
        try {
            judgeProperties.setSubmissionRatePerMinute(2);
            judgeProperties.setMaxQueuedPerUser(50);
            assertThat(postSubmission(alice, problemId, "JAVA", "class A1{}").getResponse().getStatus()).isEqualTo(201);
            assertThat(postSubmission(alice, problemId, "JAVA", "class A2{}").getResponse().getStatus()).isEqualTo(201);
            MvcResult thirdByRate = postSubmission(alice, problemId, "JAVA", "class A3{}");
            assertThat(thirdByRate.getResponse().getStatus()).isEqualTo(429);
            assertThat(thirdByRate.getResponse().getContentAsString()).contains("提交过于频繁");

            judgeProperties.setSubmissionRatePerMinute(0);
            judgeProperties.setMaxQueuedPerUser(2);
            // Two PENDING submissions already exist above, so a new one hits the queue cap.
            MvcResult blockedByQueue = postSubmission(alice, problemId, "JAVA", "class A4{}");
            assertThat(blockedByQueue.getResponse().getStatus()).isEqualTo(429);
            assertThat(blockedByQueue.getResponse().getContentAsString()).contains("排队中的提交过多");
        } finally {
            judgeProperties.setSubmissionRatePerMinute(originalRate);
            judgeProperties.setMaxQueuedPerUser(originalQueue);
        }
    }

    @Test
    void listMineOmitsSourceCodeColumn() throws Exception {
        MockHttpSession alice = createUserAndLogin("alice");
        long problemId = problemIdByTitle("A+B Problem");
        long uid = userIdByName("alice");
        createSubmission(alice, problemId, "JAVA", "public class Main{}");

        List<Submission> list = submissionService.listMine(uid);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).getSourceCode()).isNull();
        assertThat(list.get(0).getStatus()).isEqualTo(SubmissionStatus.PENDING);
        assertThat(list.get(0).getCreatedAt()).isNotNull();

        assertThat(submissionService.listForSubmissionForm(uid, problemId)).hasSize(1);
        assertThat(submissionService.listForSubmissionForm(uid, problemId).get(0).getSourceCode()).isNull();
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

    private MockHttpSession createUserAndLogin(String username) throws Exception {
        User user = new User();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode("secret1"));
        user.setRole(Role.USER);
        user.setCreatedAt(LocalDateTime.now());
        userMapper.insert(user);
        return login(username, "secret1");
    }

    private MockHttpSession admin() throws Exception {
        return login("admin", "admin123");
    }

    private long userIdByName(String username) {
        return jdbc.queryForObject("SELECT id FROM users WHERE username = ?", Long.class, username);
    }

    private long problemIdByTitle(String title) {
        return jdbc.queryForObject("SELECT id FROM problems WHERE title = ? AND is_deleted = 0", Long.class, title);
    }

    private String json(long problemId, String language, String sourceCode) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("problemId", problemId);
        body.put("language", language);
        body.put("sourceCode", sourceCode);
        return objectMapper.writeValueAsString(body);
    }

    private MvcResult postSubmission(MockHttpSession session, long problemId, String language, String sourceCode) throws Exception {
        return mockMvc.perform(post("/api/submissions").session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(problemId, language, sourceCode)))
                .andReturn();
    }

    private long createSubmission(MockHttpSession session, long problemId, String language, String sourceCode) throws Exception {
        MvcResult result = postSubmission(session, problemId, language, sourceCode);
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        Number id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        return id.longValue();
    }

    private Problem insertProblem(String title, boolean isPublic, boolean isDeleted) {
        Problem p = new Problem();
        p.setTitle(title);
        p.setDescription("测试题面");
        p.setDifficulty(Difficulty.EASY);
        p.setTimeLimitMs(1000);
        p.setMemoryLimitMb(256);
        p.setIsPublic(isPublic);
        p.setIsDeleted(isDeleted);
        LocalDateTime now = LocalDateTime.now();
        p.setCreatedAt(now);
        p.setUpdatedAt(now);
        problemMapper.insert(p);
        return p;
    }

    private long insertRawSubmission(long problemId, long userId, String language, String sourceCode,
                                     String status, String result, int passedCases, int totalCases) {
        jdbc.update("INSERT INTO submissions(problem_id, user_id, language, source_code, status, result, "
                        + "passed_cases, total_cases, time_used_ms, memory_used_kb, compile_output, created_at, finished_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                problemId, userId, language, sourceCode, status, result, passedCases, totalCases,
                10, 1024, "", LocalDateTime.now(), "FINISHED".equals(status) ? LocalDateTime.now() : null);
        return jdbc.queryForObject("SELECT MAX(id) FROM submissions", Long.class);
    }

    @Test
    void createSubmissionPersistsPendingAndReturnsId() throws Exception {
        MockHttpSession alice = createUserAndLogin("alice");
        long problemId = problemIdByTitle("A+B Problem");

        MvcResult result = postSubmission(alice, problemId, "JAVA", "public class Main{}");
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        assertThat(result.getResponse().getContentAsString()).contains("\"id\"");
        Number id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        assertThat(id).isNotNull();

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM submissions WHERE id = ?", id.longValue());
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(((Number) row.get("user_id")).longValue()).isEqualTo(userIdByName("alice"));
        assertThat(((Number) row.get("problem_id")).longValue()).isEqualTo(problemId);
        assertThat(row.get("language")).isEqualTo("JAVA");
        assertThat(row.get("result")).isNull();
        assertThat(((Number) row.get("passed_cases")).intValue()).isZero();
        assertThat(((Number) row.get("total_cases")).intValue()).isZero();
    }

    @Test
    void anonymousAndBadInputsRejected() throws Exception {
        long problemId = problemIdByTitle("A+B Problem");
        String valid = json(problemId, "JAVA", "public class Main{}");

        mockMvc.perform(post("/api/submissions").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(valid))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("未登录或会话已过期"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM submissions", Integer.class)).isZero();

        MockHttpSession alice = createUserAndLogin("alice");
        mockMvc.perform(post("/api/submissions").session(alice)
                        .contentType(MediaType.APPLICATION_JSON).content(valid))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM submissions", Integer.class)).isZero();

        mockMvc.perform(post("/api/submissions").session(alice).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(problemId, "JAVA", "   ")))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/submissions").session(alice).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(problemId, "RUST", "fn main(){}")))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/submissions").session(alice).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(999999L, "JAVA", "public class Main{}")))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/submissions").session(alice).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(problemId, "JAVA", "a".repeat(65537))))
                .andExpect(status().isBadRequest());

        Problem privateProblem = insertProblem("私有题", false, false);
        mockMvc.perform(post("/api/submissions").session(alice).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(privateProblem.getId(), "JAVA", "public class Main{}")))
                .andExpect(status().isNotFound());

        Problem deletedProblem = insertProblem("已删除题", true, true);
        mockMvc.perform(post("/api/submissions").session(alice).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json(deletedProblem.getId(), "JAVA", "public class Main{}")))
                .andExpect(status().isNotFound());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM submissions", Integer.class)).isZero();
    }

    @Test
    void ownershipEnforcedForDetailAndPages() throws Exception {
        MockHttpSession alice = createUserAndLogin("alice");
        MockHttpSession bob = createUserAndLogin("bob");
        long problemId = problemIdByTitle("A+B Problem");

        long aliceSubmissionId = createSubmission(alice, problemId, "JAVA", "public class Main{}");
        long bobSubmissionId = insertRawSubmission(problemId, userIdByName("bob"), "PYTHON", "print(1)", "PENDING", null, 0, 0);

        mockMvc.perform(get("/api/submissions/" + aliceSubmissionId).session(bob))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权查看该提交"));
        mockMvc.perform(get("/submissions/" + aliceSubmissionId).session(bob))
                .andExpect(status().isForbidden());

        MockHttpSession admin = admin();
        mockMvc.perform(get("/api/submissions/" + aliceSubmissionId).session(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(aliceSubmissionId));
        mockMvc.perform(get("/submissions/" + aliceSubmissionId).session(admin))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/submissions/" + aliceSubmissionId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("未登录或会话已过期"));
        mockMvc.perform(get("/submissions"))
                .andExpect(status().is3xxRedirection());

        mockMvc.perform(get("/submissions").session(alice))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/submissions/" + aliceSubmissionId)))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("/submissions/" + bobSubmissionId))));
    }

    @Test
    void problemDetailShowsFormOnlyWhenLoggedInAndSubmitApiWorksFromPageData() throws Exception {
        long problemId = problemIdByTitle("A+B Problem");

        mockMvc.perform(get("/problems/" + problemId))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("登录后提交")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("name=\"sourceCode\""))));

        MockHttpSession alice = createUserAndLogin("alice");
        mockMvc.perform(get("/problems/" + problemId).session(alice))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"sourceCode\"")))
                .andExpect(content().string(containsString("/js/submit.js")))
                .andExpect(content().string(containsString("_csrf")));
    }

    @Test
    void hiddenTestCasesNeverExposed() throws Exception {
        MockHttpSession alice = createUserAndLogin("alice");
        createUserAndLogin("bob");
        Problem problem = insertProblem("隐藏题", true, false);
        jdbc.update("INSERT INTO test_cases(problem_id, input, expected_output, is_sample, order_no) VALUES (?,?,?,?,1)",
                problem.getId(), "S_IN_1", "S_OUT_1", 1);
        jdbc.update("INSERT INTO test_cases(problem_id, input, expected_output, is_sample, order_no) VALUES (?,?,?,?,2)",
                problem.getId(), "HIDDEN_IN_X", "HIDDEN_OUT_X", 0);

        long submissionId = insertRawSubmission(problem.getId(), userIdByName("alice"), "JAVA",
                "public class Main{}", "FINISHED", "AC", 2, 2);
        jdbc.update("INSERT INTO submission_cases(submission_id, case_no, status, time_ms, memory_kb, output_preview) VALUES (?,?,?,?,?,?)",
                submissionId, 1, "AC", 5, 512, "S_OUT_1");
        jdbc.update("INSERT INTO submission_cases(submission_id, case_no, status, time_ms, memory_kb, output_preview) VALUES (?,?,?,?,?,?)",
                submissionId, 2, "AC", 5, 512, null);

        MvcResult jsonResult = mockMvc.perform(get("/api/submissions/" + submissionId).session(alice))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cases[0].outputPreview").value("S_OUT_1"))
                .andExpect(jsonPath("$.cases[1].outputPreview").value(nullValue()))
                .andReturn();
        String jsonBody = jsonResult.getResponse().getContentAsString();
        assertThat(jsonBody).doesNotContain("HIDDEN_IN_X").doesNotContain("HIDDEN_OUT_X").doesNotContain("bob");

        String html = mockMvc.perform(get("/submissions/" + submissionId).session(alice))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("S_OUT_1")))
                .andReturn().getResponse().getContentAsString();
        assertThat(html).doesNotContain("HIDDEN_IN_X").doesNotContain("HIDDEN_OUT_X").doesNotContain("bob");

        mockMvc.perform(get("/api/submissions/" + submissionId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("未登录或会话已过期"));
    }

    @Test
    void detailReturnsProblemTitleEvenAfterProblemSoftDeleted() throws Exception {
        MockHttpSession alice = createUserAndLogin("alice");
        long problemId = problemIdByTitle("A+B Problem");
        long submissionId = createSubmission(alice, problemId, "JAVA", "public class Main{}");

        jdbc.update("UPDATE problems SET is_deleted = 1 WHERE id = ?", problemId);

        mockMvc.perform(get("/api/submissions/" + submissionId).session(alice))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.problemTitle").value("A+B Problem"));
        mockMvc.perform(get("/submissions/" + submissionId).session(alice))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("A+B Problem")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("/problems/" + problemId))));

        jdbc.update("UPDATE problems SET is_deleted = 0, is_public = 0 WHERE id = ?", problemId);
        mockMvc.perform(get("/submissions/" + submissionId).session(alice))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("A+B Problem")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("/problems/" + problemId))));
    }

    @Test
    void exactMinuteTimestampsRenderOnListAndProblemPages() throws Exception {
        MockHttpSession alice = createUserAndLogin("alice");
        long problemId = problemIdByTitle("A+B Problem");
        long submissionId = insertRawSubmission(problemId, userIdByName("alice"), "JAVA",
                "class Main{}", "FINISHED", "AC", 1, 1);
        jdbc.update("UPDATE submissions SET created_at = ? WHERE id = ?",
                LocalDateTime.of(2026, 1, 1, 10, 0), submissionId);

        mockMvc.perform(get("/submissions").session(alice))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("2026-01-01 10:00:00")));
        mockMvc.perform(get("/problems/" + problemId).session(alice))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("2026-01-01 10:00:00")));
    }
}
