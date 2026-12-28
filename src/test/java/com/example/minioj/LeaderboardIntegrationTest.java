package com.example.minioj;

import com.example.minioj.judge.Language;
import com.example.minioj.judge.Verdict;
import com.example.minioj.leaderboard.LeaderboardRow;
import com.example.minioj.leaderboard.LeaderboardService;
import com.example.minioj.problem.Difficulty;
import com.example.minioj.problem.Problem;
import com.example.minioj.problem.ProblemMapper;
import com.example.minioj.submission.Submission;
import com.example.minioj.submission.SubmissionMapper;
import com.example.minioj.submission.SubmissionStatus;
import com.example.minioj.user.Role;
import com.example.minioj.user.User;
import com.example.minioj.user.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LeaderboardIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private LeaderboardService leaderboardService;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private ProblemMapper problemMapper;
    @Autowired
    private SubmissionMapper submissionMapper;

    private long p1;
    private long p2;
    private long p3;
    private long p4;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM submission_cases");
        jdbc.update("DELETE FROM submissions");
        jdbc.update("DELETE FROM test_cases");
        jdbc.update("DELETE FROM problems");
        jdbc.update("DELETE FROM users");

        long alice = createUser("alice", Role.USER);
        long bob = createUser("bob", Role.USER);
        long carol = createUser("carol", Role.USER);
        long dave = createUser("dave", Role.USER);
        long eve = createUser("eve", Role.USER);
        long frank = createUser("frank", Role.USER);
        long admin = createUser("admin", Role.ADMIN);

        p1 = createProblem("P1", true, false);
        p2 = createProblem("P2", true, false);
        p3 = createProblem("P3", false, false);
        p4 = createProblem("P4", true, true);

        // alice: AC p1 (10:00, 11:00), AC p2 (12:00), AC p3 private (13:00), WA p1 (09:30)
        submission(alice, p1, Verdict.AC, at(10, 0));
        submission(alice, p1, Verdict.AC, at(11, 0));
        submission(alice, p2, Verdict.AC, at(12, 0));
        submission(alice, p3, Verdict.AC, at(13, 0));
        submission(alice, p1, Verdict.WA, at(9, 30));

        // bob: AC p1 (10:05), AC p2 (12:05), WA p2, AC p4 deleted
        submission(bob, p1, Verdict.AC, at(10, 5));
        submission(bob, p2, Verdict.AC, at(12, 5));
        submission(bob, p2, Verdict.WA, at(11, 30));
        submission(bob, p4, Verdict.AC, at(13, 30));

        // carol: AC p1 (09:00)
        submission(carol, p1, Verdict.AC, at(9, 0));

        // eve: AC p1 (10:00), AC p2 (12:00)
        submission(eve, p1, Verdict.AC, at(10, 0));
        submission(eve, p2, Verdict.AC, at(12, 0));

        // frank: AC p1 (09:00), AC p2 (11:00)
        submission(frank, p1, Verdict.AC, at(9, 0));
        submission(frank, p2, Verdict.AC, at(11, 0));

        // dave: WA p1
        submission(dave, p1, Verdict.WA, at(10, 0));

        // admin: AC p1 -> excluded
        submission(admin, p1, Verdict.AC, at(8, 0));
    }

    private static LocalDateTime at(int hour, int minute) {
        return LocalDateTime.of(2026, 1, 1, hour, minute);
    }

    private long createUser(String username, Role role) {
        User user = new User();
        user.setUsername(username);
        user.setPasswordHash("x");
        user.setRole(role);
        user.setCreatedAt(LocalDateTime.now());
        userMapper.insert(user);
        return user.getId();
    }

    private long createProblem(String title, boolean isPublic, boolean isDeleted) {
        Problem problem = new Problem();
        problem.setTitle(title);
        problem.setDescription("desc");
        problem.setDifficulty(Difficulty.EASY);
        problem.setTimeLimitMs(1000);
        problem.setMemoryLimitMb(256);
        problem.setIsPublic(isPublic);
        problem.setIsDeleted(isDeleted);
        problem.setCreatedAt(LocalDateTime.now());
        problem.setUpdatedAt(LocalDateTime.now());
        problemMapper.insert(problem);
        return problem.getId();
    }

    private void submission(long userId, long problemId, Verdict result, LocalDateTime finishedAt) {
        Submission submission = new Submission();
        submission.setProblemId(problemId);
        submission.setUserId(userId);
        submission.setLanguage(Language.JAVA);
        submission.setSourceCode("class Main {}");
        submission.setStatus(SubmissionStatus.FINISHED);
        submission.setResult(result);
        submission.setPassedCases(Verdict.AC == result ? 1 : 0);
        submission.setTotalCases(1);
        submission.setTimeUsedMs(10);
        submission.setMemoryUsedKb(100);
        submission.setFinishedAt(finishedAt);
        submission.setCreatedAt(finishedAt);
        submissionMapper.insert(submission);
    }

    @Test
    void ordersBySolvedDescThenTotalSubmissionsAscThenFirstAcAscAndFilters() {
        List<LeaderboardRow> rows = leaderboardService.rows();

        assertThat(rows).extracting(LeaderboardRow::getUsername)
                .containsExactly("frank", "eve", "bob", "alice", "carol", "dave");

        LeaderboardRow frank = rows.get(0);
        assertThat(frank.getSolved()).isEqualTo(2);
        assertThat(frank.getTotalSubmissions()).isEqualTo(2);
        assertThat(frank.getFirstAcAt()).isEqualTo(at(9, 0));

        LeaderboardRow eve = rows.get(1);
        assertThat(eve.getSolved()).isEqualTo(2);
        assertThat(eve.getTotalSubmissions()).isEqualTo(2);
        assertThat(eve.getFirstAcAt()).isEqualTo(at(10, 0));

        LeaderboardRow bob = rows.get(2);
        assertThat(bob.getSolved()).isEqualTo(2);
        assertThat(bob.getTotalSubmissions()).isEqualTo(4);

        LeaderboardRow alice = rows.get(3);
        assertThat(alice.getSolved()).isEqualTo(2);
        assertThat(alice.getTotalSubmissions()).isEqualTo(5);
        assertThat(alice.getFirstAcAt()).isEqualTo(at(10, 0));

        LeaderboardRow carol = rows.get(4);
        assertThat(carol.getSolved()).isEqualTo(1);
        assertThat(carol.getTotalSubmissions()).isEqualTo(1);

        LeaderboardRow dave = rows.get(5);
        assertThat(dave.getSolved()).isEqualTo(0);
        assertThat(dave.getTotalSubmissions()).isEqualTo(1);

        assertThat(rows).noneMatch(r -> "admin".equals(r.getUsername()));
    }

    @Test
    void leaderboardPageRendersForAnonymous() throws Exception {
        mockMvc.perform(get("/leaderboard"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("frank")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("eve")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("通过题数")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("总提交数")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("admin"))));
    }
}
