package com.example.minioj;

import com.example.minioj.judge.Language;
import com.example.minioj.judge.Verdict;
import com.example.minioj.problem.Difficulty;
import com.example.minioj.problem.Problem;
import com.example.minioj.problem.ProblemMapper;
import com.example.minioj.problem.TestCase;
import com.example.minioj.problem.TestCaseMapper;
import com.example.minioj.submission.Claim;
import com.example.minioj.submission.Submission;
import com.example.minioj.submission.SubmissionCase;
import com.example.minioj.submission.SubmissionCaseMapper;
import com.example.minioj.submission.SubmissionCompletion;
import com.example.minioj.submission.SubmissionCoordinator;
import com.example.minioj.submission.SubmissionMapper;
import com.example.minioj.submission.SubmissionStatus;
import com.example.minioj.user.Role;
import com.example.minioj.user.User;
import com.example.minioj.user.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class SubmissionCoordinatorIntegrationTest {

    @Autowired
    private SubmissionCoordinator coordinator;
    @Autowired
    private SubmissionMapper submissionMapper;
    @Autowired
    private SubmissionCaseMapper submissionCaseMapper;
    @Autowired
    private ProblemMapper problemMapper;
    @Autowired
    private TestCaseMapper testCaseMapper;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM submission_cases");
        jdbc.update("DELETE FROM submissions");
        jdbc.update("DELETE FROM test_cases");
        jdbc.update("DELETE FROM problems");
        jdbc.update("DELETE FROM users");
    }

    private long createUser() {
        User user = new User();
        user.setUsername("u" + System.nanoTime() % 100000000L);
        user.setPasswordHash("x");
        user.setRole(Role.USER);
        user.setCreatedAt(LocalDateTime.now());
        userMapper.insert(user);
        return user.getId();
    }

    private long createProblem() {
        Problem problem = new Problem();
        problem.setTitle("A+B");
        problem.setDescription("desc");
        problem.setDifficulty(Difficulty.EASY);
        problem.setTimeLimitMs(1000);
        problem.setMemoryLimitMb(256);
        problem.setIsPublic(true);
        problem.setIsDeleted(false);
        problem.setCreatedAt(LocalDateTime.now());
        problem.setUpdatedAt(LocalDateTime.now());
        problemMapper.insert(problem);
        for (int i = 1; i <= 2; i++) {
            TestCase tc = new TestCase();
            tc.setProblemId(problem.getId());
            tc.setInput(i + " 2");
            tc.setExpectedOutput(String.valueOf(i + 2));
            tc.setIsSample(false);
            tc.setOrderNo(i);
            testCaseMapper.insert(tc);
        }
        return problem.getId();
    }

    private Submission seedSubmission(long userId, long problemId) {
        Submission submission = new Submission();
        submission.setProblemId(problemId);
        submission.setUserId(userId);
        submission.setLanguage(Language.JAVA);
        submission.setSourceCode("class Main { public static void main(String[] a) {} }");
        submission.setStatus(SubmissionStatus.PENDING);
        submission.setPassedCases(0);
        submission.setTotalCases(0);
        submission.setTimeUsedMs(0);
        submission.setMemoryUsedKb(0);
        submission.setCreatedAt(LocalDateTime.now());
        submissionMapper.insert(submission);
        return submission;
    }

    private List<Submission> seed(int count) {
        long userId = createUser();
        long problemId = createProblem();
        List<Submission> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(seedSubmission(userId, problemId));
        }
        return list;
    }

    private static SubmissionCase submissionCase(int caseNo, String status, int timeMs, int memoryKb, String outputPreview) {
        SubmissionCase c = new SubmissionCase();
        c.setCaseNo(caseNo);
        c.setStatus(status);
        c.setTimeMs(timeMs);
        c.setMemoryKb(memoryKb);
        c.setOutputPreview(outputPreview);
        return c;
    }

    private Map<String, Object> row(long submissionId) {
        return jdbc.queryForMap("SELECT * FROM submissions WHERE id = ?", submissionId);
    }

    @Test
    void claimHeartbeatAndFencedCompleteHappyPath() {
        Submission submission = seed(1).get(0);
        long id = submission.getId();

        Optional<Claim> claimOpt = coordinator.claimNext();
        assertThat(claimOpt).isPresent();
        Claim claim = claimOpt.get();
        assertThat(claim.submissionId()).isEqualTo(id);
        assertThat(claim.token()).hasSize(36);

        Map<String, Object> judging = row(id);
        assertThat(judging.get("status")).isEqualTo("JUDGING");
        assertThat(judging.get("judge_token")).isEqualTo(claim.token());
        assertThat(judging.get("started_at")).isNotNull();
        assertThat(judging.get("judge_heartbeat_at")).isNotNull();

        assertThat(coordinator.heartbeat(id, claim.token())).isTrue();

        SubmissionCompletion completion = new SubmissionCompletion(
                Verdict.AC, 2, 2, 30, 1024, "",
                List.of(
                        submissionCase(1, "AC", 10, 512, "3"),
                        submissionCase(2, "AC", 20, 1024, null)
                ));
        assertThat(coordinator.complete(id, claim.token(), completion)).isTrue();

        Map<String, Object> finished = row(id);
        assertThat(finished.get("status")).isEqualTo("FINISHED");
        assertThat(finished.get("result")).isEqualTo("AC");
        assertThat(finished.get("passed_cases")).isEqualTo(2);
        assertThat(finished.get("total_cases")).isEqualTo(2);
        assertThat(finished.get("time_used_ms")).isEqualTo(30);
        assertThat(finished.get("memory_used_kb")).isEqualTo(1024);
        assertThat(finished.get("finished_at")).isNotNull();

        List<Map<String, Object>> cases = jdbc.queryForList(
                "SELECT * FROM submission_cases WHERE submission_id = ? ORDER BY case_no", id);
        assertThat(cases).hasSize(2);
        assertThat(cases.get(0).get("case_no")).isEqualTo(1);
        assertThat(cases.get(0).get("output_preview")).isEqualTo("3");
        assertThat(cases.get(1).get("case_no")).isEqualTo(2);
        assertThat(cases.get(1).get("output_preview")).isNull();
    }

    @Test
    void claimNextReturnsEmptyWhenNoPending() {
        assertThat(coordinator.claimNext()).isEmpty();
    }

    @Test
    void recoveryResetsOnlyStaleJudging() {
        List<Submission> seeded = seed(2);
        long first = seeded.get(0).getId();
        long second = seeded.get(1).getId();

        Claim tokenA = coordinator.claimNext().orElseThrow();
        Claim tokenB = coordinator.claimNext().orElseThrow();
        assertThat(tokenA.submissionId()).isEqualTo(first);
        assertThat(tokenB.submissionId()).isEqualTo(second);
        assertThat(tokenA.token()).isNotEqualTo(tokenB.token());

        jdbc.update("UPDATE submissions SET judge_heartbeat_at = DATE_SUB(NOW(3), INTERVAL 61 SECOND) WHERE id = ?", second);

        assertThat(coordinator.recoverStale()).isEqualTo(1);

        Map<String, Object> firstRow = row(first);
        assertThat(firstRow.get("status")).isEqualTo("JUDGING");
        assertThat(firstRow.get("judge_token")).isEqualTo(tokenA.token());

        Map<String, Object> secondRow = row(second);
        assertThat(secondRow.get("status")).isEqualTo("PENDING");
        assertThat(secondRow.get("judge_token")).isNull();
        assertThat(secondRow.get("started_at")).isNull();
        assertThat(secondRow.get("judge_heartbeat_at")).isNull();
    }

    @Test
    void staleAttemptExceedingMaxAttemptsIsMarkedSeNotRequeued() {
        List<Submission> seeded = seed(1);
        long id = seeded.get(0).getId();
        coordinator.claimNext().orElseThrow();
        jdbc.update("UPDATE submissions SET attempt_count = 3 WHERE id = ?", id);
        jdbc.update("UPDATE submissions SET judge_heartbeat_at = DATE_SUB(NOW(3), INTERVAL 120 SECOND) WHERE id = ?", id);

        assertThat(coordinator.recoverStale()).isEqualTo(1);

        Map<String, Object> after = row(id);
        assertThat(after.get("status")).isEqualTo("FINISHED");
        assertThat(after.get("result")).isEqualTo("SE");
        assertThat(after.get("judge_token")).isNull();
        assertThat(after.get("finished_at")).isNotNull();
        assertThat(coordinator.claimNext()).isEmpty();
        assertThat(coordinator.recoverStale()).isZero();
    }

    @Test
    void staleTokenCannotCompleteOrInsertCases() {
        List<Submission> seeded = seed(2);
        long first = seeded.get(0).getId();
        long second = seeded.get(1).getId();

        Claim tokenA = coordinator.claimNext().orElseThrow();
        Claim tokenB = coordinator.claimNext().orElseThrow();
        assertThat(tokenA.submissionId()).isEqualTo(first);
        assertThat(tokenB.submissionId()).isEqualTo(second);

        jdbc.update("UPDATE submissions SET judge_heartbeat_at = DATE_SUB(NOW(3), INTERVAL 61 SECOND) WHERE id = ?", second);
        assertThat(coordinator.recoverStale()).isEqualTo(1);

        List<Long> claimedAgain = new ArrayList<>();
        Optional<Claim> claimCOpt = coordinator.claimNext();
        assertThat(claimCOpt).isPresent();
        Claim tokenC = claimCOpt.get();
        assertThat(tokenC.submissionId()).isEqualTo(second);
        assertThat(tokenC.token()).isNotEqualTo(tokenB.token());
        assertThat(coordinator.claimNext()).isEmpty();

        SubmissionCompletion staleCompletion = new SubmissionCompletion(
                Verdict.AC, 2, 2, 30, 1024, "",
                List.of(
                        submissionCase(1, "AC", 10, 512, "3"),
                        submissionCase(2, "AC", 20, 1024, "5")
                ));
        assertThat(coordinator.complete(second, tokenB.token(), staleCompletion)).isFalse();

        Map<String, Object> afterStale = row(second);
        assertThat(afterStale.get("status")).isEqualTo("JUDGING");
        assertThat(afterStale.get("judge_token")).isEqualTo(tokenC.token());
        assertThat(afterStale.get("result")).isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM submission_cases WHERE submission_id = ?", Integer.class, second))
                .isZero();

        SubmissionCompletion freshCompletion = new SubmissionCompletion(
                Verdict.WA, 1, 2, 12, 256, "compile msg",
                List.of(submissionCase(1, "AC", 10, 256, "3")));
        assertThat(coordinator.complete(second, tokenC.token(), freshCompletion)).isTrue();

        Map<String, Object> afterFresh = row(second);
        assertThat(afterFresh.get("status")).isEqualTo("FINISHED");
        assertThat(afterFresh.get("result")).isEqualTo("WA");
        assertThat(afterFresh.get("passed_cases")).isEqualTo(1);
        assertThat(afterFresh.get("total_cases")).isEqualTo(2);
        assertThat(afterFresh.get("compile_output")).isEqualTo("compile msg");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM submission_cases WHERE submission_id = ?", Integer.class, second))
                .isEqualTo(1);

        // An unclaimed PENDING submission cannot be completed by any token.
        Submission pending = seedSubmission(seeded.get(0).getUserId(), seeded.get(0).getProblemId());
        assertThat(coordinator.complete(pending.getId(), "any-token", freshCompletion)).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM submission_cases WHERE submission_id = ?", Integer.class, pending.getId()))
                .isZero();
        assertThat(row(pending.getId()).get("status")).isEqualTo("PENDING");
    }

    @Test
    @Timeout(30)
    void concurrentClaimsNeverDuplicate() throws Exception {
        List<Submission> seeded = seed(20);
        Set<Long> expectedIds = new HashSet<>();
        for (Submission s : seeded) {
            expectedIds.add(s.getId());
        }

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        ConcurrentLinkedQueue<Claim> claimed = new ConcurrentLinkedQueue<>();
        List<Throwable> errors = new ArrayList<>();

        try {
            for (int t = 0; t < threads; t++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        go.await();
                        while (true) {
                            Optional<Claim> c = coordinator.claimNext();
                            if (c.isEmpty()) {
                                break;
                            }
                            claimed.add(c.get());
                        }
                    } catch (Throwable e) {
                        synchronized (errors) {
                            errors.add(e);
                        }
                    }
                });
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(25, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(errors).isEmpty();
        List<Long> ids = new ArrayList<>();
        for (Claim c : claimed) {
            ids.add(c.submissionId());
        }
        assertThat(ids).hasSize(20);
        assertThat(new HashSet<>(ids)).hasSize(20);
        assertThat(new HashSet<>(ids)).isEqualTo(expectedIds);

        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM submissions WHERE id IN (" + ids.stream().map(String::valueOf).reduce((a, b) -> a + "," + b).orElse("0") + ")");
        assertThat(rows).hasSize(20);
        Set<String> tokens = new HashSet<>();
        for (Map<String, Object> r : rows) {
            assertThat(r.get("status")).isEqualTo("JUDGING");
            assertThat(r.get("judge_token")).isNotNull();
            tokens.add((String) r.get("judge_token"));
        }
        assertThat(tokens).hasSize(20);
    }

    @Test
    void nullHeartbeatJudgingRowsAreRecoveredOrMarkedSe() {
        long userId = createUser();
        long problemId = createProblem();
        Submission stalePending = seedSubmission(userId, problemId);
        Submission exhausted = seedSubmission(userId, problemId);
        String token1 = coordinator.claimNext().orElseThrow().token();
        String token2 = coordinator.claimNext().orElseThrow().token();
        assertThat(token1).isNotBlank();
        assertThat(token2).isNotBlank();

        jdbc.update("UPDATE submissions SET judge_heartbeat_at = NULL WHERE id = ?", stalePending.getId());
        jdbc.update("UPDATE submissions SET judge_heartbeat_at = NULL, attempt_count = 5 WHERE id = ?", exhausted.getId());

        coordinator.recoverStale();

        assertThat(row(stalePending.getId()).get("status")).isEqualTo("PENDING");
        Map<String, Object> failedRow = row(exhausted.getId());
        assertThat(failedRow.get("status")).isEqualTo("FINISHED");
        assertThat(failedRow.get("result")).isEqualTo("SE");
    }

    @Test
    @Timeout(20)
    void concurrentCompleteWithSameTokenOnlyInsertsCasesOnce() throws Exception {
        long userId = createUser();
        long problemId = createProblem();
        Submission s = seedSubmission(userId, problemId);
        Claim claim = coordinator.claimNext().orElseThrow();
        assertThat(claim.submissionId()).isEqualTo(s.getId());

        SubmissionCompletion completion = new SubmissionCompletion(
                Verdict.AC, 2, 2, 20, 512, "",
                List.of(submissionCase(1, "AC", 10, 256, "3"), submissionCase(2, "AC", 10, 256, "5")));

        CountDownLatch go = new CountDownLatch(1);
        ConcurrentLinkedQueue<Boolean> outcomes = new ConcurrentLinkedQueue<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 2; i++) {
                pool.submit(() -> {
                    try {
                        go.await();
                        outcomes.add(coordinator.complete(claim.submissionId(), claim.token(), completion));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            go.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(outcomes).hasSize(2);
        assertThat(outcomes.stream().filter(Boolean::booleanValue).count()).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM submission_cases WHERE submission_id = ?",
                Integer.class, s.getId())).isEqualTo(2);
    }
}
