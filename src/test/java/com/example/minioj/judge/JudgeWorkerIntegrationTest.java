package com.example.minioj.judge;

import com.example.minioj.config.DataInitializer;
import com.example.minioj.problem.Problem;
import com.example.minioj.problem.ProblemMapper;
import com.example.minioj.problem.TestCase;
import com.example.minioj.problem.TestCaseMapper;
import com.example.minioj.submission.Claim;
import com.example.minioj.submission.Submission;
import com.example.minioj.submission.SubmissionCoordinator;
import com.example.minioj.submission.SubmissionMapper;
import com.example.minioj.submission.SubmissionStatus;
import com.example.minioj.user.Role;
import com.example.minioj.user.User;
import com.example.minioj.user.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
class JudgeWorkerIntegrationTest {

    @MockitoBean
    private CodeRunner codeRunner;

    @Autowired
    private JudgeWorker worker;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataInitializer dataInitializer;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private ProblemMapper problemMapper;
    @Autowired
    private TestCaseMapper testCaseMapper;
    @Autowired
    private SubmissionMapper submissionMapper;
    @Autowired
    private SubmissionCoordinator coordinator;
    @Autowired
    private JudgeProperties judgeProperties;

    private long userId;
    private long problemId;
    private long submissionId;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM submission_cases");
        jdbc.update("DELETE FROM submissions");
        jdbc.update("DELETE FROM test_cases");
        jdbc.update("DELETE FROM problems");
        jdbc.update("DELETE FROM users");
        dataInitializer.run();

        Problem problem = problemMapper.selectList(null).stream()
                .filter(p -> "A+B Problem".equals(p.getTitle()))
                .findFirst().orElseThrow();

        List<TestCase> existing = testCaseMapper.selectList(null).stream()
                .filter(tc -> tc.getProblemId().equals(problem.getId()))
                .sorted((a, b) -> a.getId().compareTo(b.getId()))
                .toList();
        TestCase sample = existing.get(0);
        sample.setInput("1 2");
        sample.setExpectedOutput("3");
        sample.setIsSample(true);
        sample.setOrderNo(1);
        testCaseMapper.updateById(sample);

        TestCase hidden = existing.get(1);
        hidden.setInput("100 200");
        hidden.setExpectedOutput("300");
        hidden.setIsSample(false);
        hidden.setOrderNo(2);
        testCaseMapper.updateById(hidden);

        TestCase third = new TestCase();
        third.setProblemId(problem.getId());
        third.setInput("-1 -1");
        third.setExpectedOutput("-2");
        third.setIsSample(false);
        third.setOrderNo(3);
        testCaseMapper.insert(third);

        User alice = new User();
        alice.setUsername("alice");
        alice.setPasswordHash("x");
        alice.setRole(Role.USER);
        alice.setCreatedAt(LocalDateTime.now());
        userMapper.insert(alice);
        userId = alice.getId();
        problemId = problem.getId();

        submissionId = seedSubmission(problemId, userId);
    }

    private long seedSubmission(long problemId, long userId) {
        Submission submission = new Submission();
        submission.setProblemId(problemId);
        submission.setUserId(userId);
        submission.setLanguage(Language.JAVA);
        submission.setSourceCode("public class Main { public static void main(String[] a) {} }");
        submission.setStatus(SubmissionStatus.PENDING);
        submission.setPassedCases(0);
        submission.setTotalCases(0);
        submission.setTimeUsedMs(0);
        submission.setMemoryUsedKb(0);
        submission.setCreatedAt(LocalDateTime.now());
        submissionMapper.insert(submission);
        return submission.getId();
    }

    private static CaseRunResult runResult(String stdout, long timeMs, long memoryKb) {
        return new CaseRunResult(Termination.COMPLETED, false, 0, stdout, "", timeMs, memoryKb, false);
    }

    private Map<String, Object> row(long id) {
        return jdbc.queryForMap("SELECT * FROM submissions WHERE id = ?", id);
    }

    private int caseCount(long id) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM submission_cases WHERE submission_id = ?", Integer.class, id);
        return n == null ? 0 : n;
    }

    @Test
    void heartbeatRejectionAbortsRemainingCasesWithoutResultWrite() throws Exception {
        long originalInterval = judgeProperties.getHeartbeatIntervalMs();
        judgeProperties.setHeartbeatIntervalMs(40);
        try {
            Claim claim = coordinator.claimNext().orElseThrow();
            submissionId = claim.submissionId();
            when(codeRunner.compile(anyLong(), anyString(), any(Language.class), anyString()))
                    .thenReturn(new CompileResult(true, false, ""));
            when(codeRunner.run(anyLong(), anyString(), any(Language.class), anyInt(), anyInt(), anyInt(), anyString()))
                    .thenAnswer(inv -> {
                        jdbc.update("UPDATE submissions SET judge_token = 'other-worker-token' WHERE id = ?", submissionId);
                        Thread.sleep(250);
                        return runResult("3", 20, 100);
                    });

            worker.judge(claim);

            verify(codeRunner, times(1)).run(anyLong(), anyString(), any(Language.class), anyInt(), anyInt(), anyInt(), anyString());
            assertThat(row(submissionId).get("status")).isEqualTo("JUDGING");
            assertThat(caseCount(submissionId)).isZero();
        } finally {
            judgeProperties.setHeartbeatIntervalMs(originalInterval);
        }
    }

    @Test
    void allCasesAcceptedRecordsAggregatesAndSamplePreviewOnly() {
        when(codeRunner.compile(anyLong(), anyString(), any(Language.class), anyString()))
                .thenReturn(new CompileResult(true, false, ""));
        when(codeRunner.run(anyLong(), anyString(), any(Language.class), anyInt(), anyInt(), anyInt(), anyString()))
                .thenAnswer(inv -> {
                    int caseNo = inv.getArgument(5);
                    if (caseNo == 1) {
                        return runResult("3", 10, 100);
                    }
                    if (caseNo == 2) {
                        return runResult("300", 20, 200);
                    }
                    return runResult("-2", 30, 300);
                });

        assertThat(worker.judgeNext()).isTrue();

        Map<String, Object> result = row(submissionId);
        assertThat(result.get("status")).isEqualTo("FINISHED");
        assertThat(result.get("result")).isEqualTo("AC");
        assertThat(result.get("passed_cases")).isEqualTo(3);
        assertThat(result.get("total_cases")).isEqualTo(3);
        assertThat(result.get("time_used_ms")).isEqualTo(60);
        assertThat(result.get("memory_used_kb")).isEqualTo(300);

        List<Map<String, Object>> cases = jdbc.queryForList(
                "SELECT * FROM submission_cases WHERE submission_id = ? ORDER BY case_no", submissionId);
        assertThat(cases).hasSize(3);
        for (int i = 0; i < 3; i++) {
            assertThat(cases.get(i).get("case_no")).isEqualTo(i + 1);
            assertThat(cases.get(i).get("status")).isEqualTo("AC");
        }
        assertThat(cases.get(0).get("output_preview")).isEqualTo("3");
        assertThat(cases.get(1).get("output_preview")).isNull();
        assertThat(cases.get(2).get("output_preview")).isNull();

        verify(codeRunner, times(1)).cleanup(eq(submissionId), anyString());
        assertThat(worker.judgeNext()).isFalse();
    }

    @Test
    void stopsAtFirstNonAc() {
        when(codeRunner.compile(anyLong(), anyString(), any(Language.class), anyString()))
                .thenReturn(new CompileResult(true, false, ""));
        when(codeRunner.run(anyLong(), anyString(), any(Language.class), anyInt(), anyInt(), anyInt(), anyString()))
                .thenAnswer(inv -> {
                    int caseNo = inv.getArgument(5);
                    if (caseNo == 1) {
                        return runResult("3", 10, 100);
                    }
                    return runResult("0", 20, 200);
                });

        assertThat(worker.judgeNext()).isTrue();

        Map<String, Object> result = row(submissionId);
        assertThat(result.get("status")).isEqualTo("FINISHED");
        assertThat(result.get("result")).isEqualTo("WA");
        assertThat(result.get("passed_cases")).isEqualTo(1);
        assertThat(result.get("total_cases")).isEqualTo(3);
        assertThat(caseCount(submissionId)).isEqualTo(2);
        verify(codeRunner, times(2)).run(anyLong(), anyString(), any(Language.class), anyInt(), anyInt(), anyInt(), anyString());
    }

    @Test
    void timeoutWithExit137IsTleNotMle() {
        when(codeRunner.compile(anyLong(), anyString(), any(Language.class), anyString()))
                .thenReturn(new CompileResult(true, false, ""));
        when(codeRunner.run(anyLong(), anyString(), any(Language.class), anyInt(), anyInt(), anyInt(), anyString()))
                .thenReturn(new CaseRunResult(Termination.TIMEOUT, true, 137, "", "", 2000, 0, false));

        assertThat(worker.judgeNext()).isTrue();

        Map<String, Object> result = row(submissionId);
        assertThat(result.get("status")).isEqualTo("FINISHED");
        assertThat(result.get("result")).isEqualTo("TLE");
        List<Map<String, Object>> cases = jdbc.queryForList(
                "SELECT * FROM submission_cases WHERE submission_id = ? ORDER BY case_no", submissionId);
        assertThat(cases).hasSize(1);
        assertThat(cases.get(0).get("status")).isEqualTo("TLE");
    }

    @Test
    void javaHeapOomStderrIsMle() {
        when(codeRunner.compile(anyLong(), anyString(), any(Language.class), anyString()))
                .thenReturn(new CompileResult(true, false, ""));
        when(codeRunner.run(anyLong(), anyString(), any(Language.class), anyInt(), anyInt(), anyInt(), anyString()))
                .thenReturn(new CaseRunResult(Termination.COMPLETED, false, 1, "", "java.lang.OutOfMemoryError: Java heap space", 50, 0, false));

        assertThat(worker.judgeNext()).isTrue();

        Map<String, Object> result = row(submissionId);
        assertThat(result.get("status")).isEqualTo("FINISHED");
        assertThat(result.get("result")).isEqualTo("MLE");
    }

    @Test
    void compileFailureIsCeWithCompileOutput() {
        when(codeRunner.compile(anyLong(), anyString(), any(Language.class), anyString()))
                .thenReturn(new CompileResult(false, false, "Main.java:1: error: ';' expected"));

        assertThat(worker.judgeNext()).isTrue();

        Map<String, Object> result = row(submissionId);
        assertThat(result.get("status")).isEqualTo("FINISHED");
        assertThat(result.get("result")).isEqualTo("CE");
        assertThat(result.get("passed_cases")).isEqualTo(0);
        assertThat(result.get("total_cases")).isEqualTo(3);
        assertThat(String.valueOf(result.get("compile_output"))).contains("Main.java:1: error: ';' expected");
        assertThat(caseCount(submissionId)).isZero();
        verify(codeRunner, never()).run(anyLong(), anyString(), any(Language.class), anyInt(), anyInt(), anyInt(), anyString());
    }

    @Test
    void dockerErrorBecomesSe() {
        when(codeRunner.compile(anyLong(), anyString(), any(Language.class), anyString()))
                .thenReturn(new CompileResult(false, true, "docker: Cannot connect"));
        assertThat(worker.judgeNext()).isTrue();
        assertThat(row(submissionId).get("status")).isEqualTo("FINISHED");
        assertThat(row(submissionId).get("result")).isEqualTo("SE");
        assertThat(caseCount(submissionId)).isZero();
    }

    @Test
    void dockerErrorDuringRunBecomesSe() {
        when(codeRunner.compile(anyLong(), anyString(), any(Language.class), anyString()))
                .thenReturn(new CompileResult(true, false, ""));
        when(codeRunner.run(anyLong(), anyString(), any(Language.class), anyInt(), anyInt(), anyInt(), anyString()))
                .thenReturn(new CaseRunResult(Termination.COMPLETED, false, -1, "", "", 0, 0, true));

        assertThat(worker.judgeNext()).isTrue();

        Map<String, Object> result = row(submissionId);
        assertThat(result.get("status")).isEqualTo("FINISHED");
        assertThat(result.get("result")).isEqualTo("SE");
        List<Map<String, Object>> cases = jdbc.queryForList(
                "SELECT * FROM submission_cases WHERE submission_id = ? ORDER BY case_no", submissionId);
        assertThat(cases).hasSize(1);
        assertThat(cases.get(0).get("status")).isEqualTo("SE");
    }

    @Test
    void staleAttemptIsDiscardedAfterTakeover() {
        final String[] newToken = new String[1];
        when(codeRunner.compile(anyLong(), anyString(), any(Language.class), anyString()))
                .thenReturn(new CompileResult(true, false, ""));
        doAnswer(inv -> {
            String oldToken = jdbc.queryForObject(
                    "SELECT judge_token FROM submissions WHERE id = ?", String.class, submissionId);
            jdbc.update("UPDATE submissions SET status = 'PENDING', judge_token = NULL WHERE id = ?", submissionId);
            Claim fresh = coordinator.claimNext().orElseThrow();
            assertThat(fresh.token()).isNotEqualTo(oldToken);
            newToken[0] = fresh.token();
            return runResult("3", 10, 100);
        }).when(codeRunner).run(anyLong(), anyString(), any(Language.class), anyInt(), anyInt(), anyInt(), anyString());

        // Claim happens inside judgeNext; the first case run triggers the takeover above.
        assertThat(worker.judgeNext()).isTrue();

        Map<String, Object> result = row(submissionId);
        assertThat(result.get("status")).isEqualTo("JUDGING");
        assertThat(result.get("judge_token")).isEqualTo(newToken[0]);
        assertThat(result.get("result")).isNull();
        assertThat(caseCount(submissionId)).isZero();
    }

    @Test
    void interruptedJudgeLeavesSubmissionForRecoveryInsteadOfWritingSe() {
        when(codeRunner.compile(anyLong(), anyString(), any(Language.class), anyString()))
                .thenAnswer(inv -> {
                    Thread.currentThread().interrupt();
                    return new CompileResult(false, true, "编译被中断");
                });
        try {
            assertThat(worker.judgeNext()).isTrue();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            Map<String, Object> result = row(submissionId);
            assertThat(result.get("status")).isEqualTo("JUDGING");
            assertThat(result.get("result")).isNull();
            assertThat(result.get("attempt_count")).isEqualTo(1);
            assertThat(caseCount(submissionId)).isZero();
        } finally {
            Thread.interrupted();
        }
    }
}
