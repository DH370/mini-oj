package com.example.minioj;

import com.example.minioj.config.DataInitializer;
import com.example.minioj.problem.Problem;
import com.example.minioj.problem.ProblemMapper;
import com.example.minioj.problem.ProblemService;
import com.example.minioj.problem.TestCase;
import com.example.minioj.problem.TestCaseMapper;
import com.example.minioj.user.Role;
import com.example.minioj.user.User;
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
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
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
class ProblemAdminIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataInitializer dataInitializer;
    @Autowired
    private ProblemMapper problemMapper;
    @Autowired
    private TestCaseMapper testCaseMapper;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private ProblemService problemService;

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

    private MockHttpSession admin() throws Exception {
        return login("admin", "admin123");
    }

    private MockHttpSession alice() throws Exception {
        User user = new User();
        user.setUsername("alice");
        user.setPasswordHash(passwordEncoder.encode("secret1"));
        user.setRole(Role.USER);
        user.setCreatedAt(LocalDateTime.now());
        userMapper.insert(user);
        return login("alice", "secret1");
    }

    private long problemIdByTitle(String title) {
        return problemMapper.selectList(null).stream()
                .filter(p -> p.getTitle().equals(title))
                .findFirst()
                .map(Problem::getId)
                .orElseThrow();
    }

    private ResultActions createProblem(MockHttpSession admin, String title, String isPublic) throws Exception {
        return mockMvc.perform(post("/admin/problems").session(admin).with(csrf())
                        .param("title", title)
                        .param("description", "题目描述")
                        .param("difficulty", "EASY")
                        .param("timeLimitMs", "1000")
                        .param("memoryLimitMb", "256")
                        .param("isPublic", isPublic)
                        .param("firstInput", "2 3")
                        .param("firstExpectedOutput", "5")
                        .param("firstIsSample", "true"));
    }

    @Test
    void seededProblemsAndSamplesVisibleWithoutHiddenData() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(view().name("problems/list"))
                .andExpect(content().string(containsString("A+B Problem")))
                .andExpect(content().string(containsString("最大值")));

        long id = problemIdByTitle("A+B Problem");
        mockMvc.perform(get("/problems/" + id))
                .andExpect(status().isOk())
                .andExpect(view().name("problems/detail"))
                .andExpect(content().string(containsString("1 2")))
                .andExpect(content().string(containsString("3")))
                .andExpect(content().string(not(containsString("100 200"))))
                .andExpect(content().string(not(containsString("300"))));
    }

    @Test
    void adminCreateProblemRequiresAtLeastOneTestCase() throws Exception {
        MockHttpSession admin = admin();
        int before = jdbc.queryForObject("SELECT COUNT(*) FROM problems", Integer.class);

        mockMvc.perform(post("/admin/problems").session(admin).with(csrf())
                        .param("title", "新题目")
                        .param("description", "题目描述")
                        .param("difficulty", "EASY")
                        .param("timeLimitMs", "1000")
                        .param("memoryLimitMb", "256")
                        .param("isPublic", "true")
                        .param("firstInput", "1 2"))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/problem-form"))
                .andExpect(content().string(containsString("至少需要 1 个测试点")));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM problems", Integer.class)).isEqualTo(before);

        mockMvc.perform(post("/admin/problems").session(admin).with(csrf())
                        .param("title", "新题目")
                        .param("description", "题目描述")
                        .param("difficulty", "EASY")
                        .param("timeLimitMs", "1000")
                        .param("memoryLimitMb", "256")
                        .param("isPublic", "true")
                        .param("firstInput", "1 2")
                        .param("firstExpectedOutput", "4")
                        .param("firstIsSample", "true"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/admin/problems/*"));

        long id = problemIdByTitle("新题目");
        List<Map<String, Object>> cases = jdbc.queryForList(
                "SELECT input, expected_output, order_no, is_sample FROM test_cases WHERE problem_id = ?", id);
        assertThat(cases).hasSize(1);
        assertThat(cases.get(0).get("order_no")).isEqualTo(1);
        Object sampleFlag = cases.get(0).get("is_sample");
        assertThat(sampleFlag instanceof Boolean ? (Boolean) sampleFlag : ((Number) sampleFlag).intValue() == 1)
                .isTrue();

        mockMvc.perform(get("/admin/problems/" + id).session(admin))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("1 2")))
                .andExpect(content().string(containsString("4")));
    }

    @Test
    void adminValidationRejectsBadLimits() throws Exception {
        MockHttpSession admin = admin();
        mockMvc.perform(post("/admin/problems").session(admin).with(csrf())
                        .param("title", "坏内存")
                        .param("description", "题目描述")
                        .param("difficulty", "EASY")
                        .param("timeLimitMs", "1000")
                        .param("memoryLimitMb", "32")
                        .param("isPublic", "true")
                        .param("firstInput", "1 2")
                        .param("firstExpectedOutput", "3"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("内存限制需在 128–1024 MB")));

        mockMvc.perform(post("/admin/problems").session(admin).with(csrf())
                        .param("title", "坏时间")
                        .param("description", "题目描述")
                        .param("difficulty", "EASY")
                        .param("timeLimitMs", "999999")
                        .param("memoryLimitMb", "256")
                        .param("isPublic", "true")
                        .param("firstInput", "1 2")
                        .param("firstExpectedOutput", "3"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("时间限制需在 500–10000 ms")));

        mockMvc.perform(post("/admin/problems").session(admin).with(csrf())
                        .param("title", "小限时")
                        .param("description", "题目描述")
                        .param("difficulty", "EASY")
                        .param("timeLimitMs", "100")
                        .param("memoryLimitMb", "256")
                        .param("isPublic", "true")
                        .param("firstInput", "1 2")
                        .param("firstExpectedOutput", "3"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("时间限制需在 500–10000 ms")));

        assertThat(problemMapper.selectCount(null)).isEqualTo(2);
    }

    @Test
    void adminAddUpdateAndDeleteTestCasesKeepingAtLeastOne() throws Exception {
        MockHttpSession admin = admin();
        createProblem(admin, "单点题", "true").andExpect(status().is3xxRedirection());
        long id = problemIdByTitle("单点题");
        TestCase only = testCaseMapper.selectList(null).stream()
                .filter(tc -> tc.getProblemId() == id)
                .findFirst()
                .orElseThrow();

        // Deleting the only test case must fail: still 1 row.
        mockMvc.perform(post("/admin/problems/" + id + "/cases/" + only.getId() + "/delete")
                        .session(admin).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(caseCount(id)).isEqualTo(1);

        // Add a second case.
        mockMvc.perform(post("/admin/problems/" + id + "/cases").session(admin).with(csrf())
                        .param("input", "10 20")
                        .param("expectedOutput", "30")
                        .param("isSample", "true")
                        .param("orderNo", "2"))
                .andExpect(status().is3xxRedirection());
        assertThat(caseCount(id)).isEqualTo(2);

        TestCase second = testCaseMapper.selectList(null).stream()
                .filter(tc -> tc.getProblemId() == id && tc.getOrderNo() == 2)
                .findFirst()
                .orElseThrow();

        // Update the second case.
        mockMvc.perform(post("/admin/problems/" + id + "/cases/" + second.getId())
                        .session(admin).with(csrf())
                        .param("input", "10 20")
                        .param("expectedOutput", "33")
                        .param("isSample", "true")
                        .param("orderNo", "2"))
                .andExpect(status().is3xxRedirection());
        assertThat(testCaseMapper.selectById(second.getId()).getExpectedOutput()).isEqualTo("33");

        // Delete the first case: 1 row remains.
        mockMvc.perform(post("/admin/problems/" + id + "/cases/" + only.getId() + "/delete")
                        .session(admin).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(caseCount(id)).isEqualTo(1);
    }

    private int caseCount(long problemId) {
        return testCaseMapper.selectList(null).stream()
                .filter(tc -> tc.getProblemId() == problemId)
                .toList()
                .size();
    }

    @Test
    void duplicateOrderNoIsRejectedOnAddAndUpdate() throws Exception {
        MockHttpSession admin = admin();
        createProblem(admin, "顺序号题", "true").andExpect(status().is3xxRedirection());
        long id = problemIdByTitle("顺序号题");

        mockMvc.perform(post("/admin/problems/" + id + "/cases").session(admin).with(csrf())
                        .param("input", "10 20")
                        .param("expectedOutput", "30")
                        .param("orderNo", "1"))
                .andExpect(status().is3xxRedirection());
        assertThat(caseCount(id)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM test_cases WHERE problem_id = ? AND order_no = 1", Integer.class, id)).isEqualTo(1);

        mockMvc.perform(post("/admin/problems/" + id + "/cases").session(admin).with(csrf())
                        .param("input", "1 2")
                        .param("expectedOutput", "3")
                        .param("orderNo", "2"))
                .andExpect(status().is3xxRedirection());
        assertThat(caseCount(id)).isEqualTo(2);
        Long secondId = jdbc.queryForObject(
                "SELECT id FROM test_cases WHERE problem_id = ? AND order_no = 2", Long.class, id);

        mockMvc.perform(post("/admin/problems/" + id + "/cases/" + secondId).session(admin).with(csrf())
                        .param("input", "1 2")
                        .param("expectedOutput", "3")
                        .param("orderNo", "1"))
                .andExpect(status().is3xxRedirection());
        assertThat(jdbc.queryForObject(
                "SELECT order_no FROM test_cases WHERE id = ?", Integer.class, secondId)).isEqualTo(2);
    }

    @Test
    void oversizedTestCaseDataIsRejected() throws Exception {
        MockHttpSession admin = admin();
        createProblem(admin, "大测试点题", "true").andExpect(status().is3xxRedirection());
        long id = problemIdByTitle("大测试点题");

        mockMvc.perform(post("/admin/problems/" + id + "/cases").session(admin).with(csrf())
                        .param("input", "x".repeat(1_000_001))
                        .param("expectedOutput", "5")
                        .param("orderNo", "2"))
                .andExpect(status().is3xxRedirection());

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM test_cases WHERE problem_id = ?", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void restoreFailsWithoutTestCases() throws Exception {
        MockHttpSession admin = admin();
        long id = problemIdByTitle("最大值");
        mockMvc.perform(post("/admin/problems/" + id + "/delete").session(admin).with(csrf()))
                .andExpect(status().is3xxRedirection());
        jdbc.update("DELETE FROM test_cases WHERE problem_id = ?", id);

        mockMvc.perform(post("/admin/problems/" + id + "/restore").session(admin).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/problems"));
        assertThat(problemMapper.selectById(id).getIsDeleted()).isTrue();
    }

    @Test
    void softDeleteHidesProblemFromPublicButKeepsHistoryVisibleToAdmin() throws Exception {
        MockHttpSession admin = admin();
        long id = problemIdByTitle("A+B Problem");

        mockMvc.perform(post("/admin/problems/" + id + "/delete").session(admin).with(csrf()))
                .andExpect(status().is3xxRedirection());

        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("A+B Problem"))));
        mockMvc.perform(get("/problems/" + id)).andExpect(status().isNotFound());
        mockMvc.perform(get("/admin/problems").session(admin))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("A+B Problem")));
        assertThat(jdbc.queryForObject("SELECT is_deleted FROM problems WHERE id = ?", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void privateProblemNotVisibleToUsers() throws Exception {
        MockHttpSession admin = admin();
        createProblem(admin, "内部题", "false").andExpect(status().is3xxRedirection());
        long id = problemIdByTitle("内部题");

        mockMvc.perform(get("/problems/" + id)).andExpect(status().isNotFound());

        MockHttpSession alice = alice();
        mockMvc.perform(get("/problems/" + id).session(alice)).andExpect(status().isNotFound());

        mockMvc.perform(get("/admin/problems/" + id).session(admin))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("内部题")));
    }

    @Test
    void softDeletedProblemCanBeRestored() throws Exception {
        MockHttpSession admin = admin();
        long id = problemIdByTitle("最大值");

        mockMvc.perform(post("/admin/problems/" + id + "/delete").session(admin).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(problemMapper.selectById(id).getIsDeleted()).isTrue();

        mockMvc.perform(post("/admin/problems/" + id + "/restore").session(admin).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/problems"));
        assertThat(problemMapper.selectById(id).getIsDeleted()).isFalse();
    }

    @Test
    void invalidUpdateKeepsFormInputsAndShowsChineseError() throws Exception {
        MockHttpSession admin = admin();
        long id = problemIdByTitle("A+B Problem");

        mockMvc.perform(post("/admin/problems/" + id).session(admin).with(csrf())
                        .param("title", "改后的标题")
                        .param("description", "输入两个整数 a、b，输出它们的和。")
                        .param("difficulty", "EASY")
                        .param("timeLimitMs", "100")
                        .param("memoryLimitMb", "256")
                        .param("isPublic", "true"))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/problem-cases"))
                .andExpect(content().string(containsString("时间限制需在 500–10000 ms")))
                .andExpect(content().string(containsString("value=\"100\"")));

        assertThat(problemMapper.selectById(id).getTitle()).isEqualTo("A+B Problem");
    }

    @Test
    void editProblemDoesNotTouchTestCases() throws Exception {
        MockHttpSession admin = admin();
        long id = problemIdByTitle("A+B Problem");
        List<Map<String, Object>> before = jdbc.queryForList(
                "SELECT id, input, expected_output, is_sample, order_no FROM test_cases WHERE problem_id = ? ORDER BY id", id);

        mockMvc.perform(post("/admin/problems/" + id).session(admin).with(csrf())
                        .param("title", "A+B Problem (改)")
                        .param("description", "输入两个整数 a、b，输出它们的和。")
                        .param("difficulty", "EASY")
                        .param("timeLimitMs", "1000")
                        .param("memoryLimitMb", "256")
                        .param("isPublic", "true"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/problems/" + id));

        assertThat(problemMapper.selectById(id).getTitle()).isEqualTo("A+B Problem (改)");
        List<Map<String, Object>> after = jdbc.queryForList(
                "SELECT id, input, expected_output, is_sample, order_no FROM test_cases WHERE problem_id = ? ORDER BY id", id);
        assertThat(after).isEqualTo(before);
    }

    @Test
    void regularUserCannotModifyProblems() throws Exception {
        MockHttpSession alice = alice();
        int before = jdbc.queryForObject("SELECT COUNT(*) FROM problems", Integer.class);

        mockMvc.perform(post("/admin/problems").session(alice).with(csrf())
                        .param("title", "越权题")
                        .param("description", "题目描述")
                        .param("difficulty", "EASY")
                        .param("timeLimitMs", "1000")
                        .param("memoryLimitMb", "256")
                        .param("isPublic", "true")
                        .param("firstInput", "1 2")
                        .param("firstExpectedOutput", "3"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/admin/problems").with(csrf())
                        .param("title", "匿名题")
                        .param("description", "题目描述")
                        .param("difficulty", "EASY")
                        .param("timeLimitMs", "1000")
                        .param("memoryLimitMb", "256")
                        .param("isPublic", "true")
                        .param("firstInput", "1 2")
                        .param("firstExpectedOutput", "3"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login"));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM problems", Integer.class)).isEqualTo(before);
    }

    @Test
    void concurrentDeletesOfTheLastTwoCasesLeaveOneCase() throws Exception {
        long id = problemIdByTitle("A+B Problem");
        List<TestCase> cases = problemService.allCases(id);
        assertThat(cases).hasSize(2);
        long firstId = cases.get(0).getId();
        long secondId = cases.get(1).getId();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first = pool.submit(() -> {
                ready.countDown();
                start.await();
                try {
                    problemService.deleteCase(id, firstId);
                    return true;
                } catch (IllegalArgumentException e) {
                    return false;
                }
            });
            Future<Boolean> second = pool.submit(() -> {
                ready.countDown();
                start.await();
                try {
                    problemService.deleteCase(id, secondId);
                    return true;
                } catch (IllegalArgumentException e) {
                    return false;
                }
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            boolean firstDeleted = first.get(10, TimeUnit.SECONDS);
            boolean secondDeleted = second.get(10, TimeUnit.SECONDS);

            assertThat((firstDeleted ? 1 : 0) + (secondDeleted ? 1 : 0)).isEqualTo(1);
            assertThat(caseCount(id)).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }
}
