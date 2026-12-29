package com.example.minioj.judge;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.minioj.problem.Problem;
import com.example.minioj.problem.ProblemMapper;
import com.example.minioj.problem.TestCase;
import com.example.minioj.problem.TestCaseMapper;
import com.example.minioj.submission.Claim;
import com.example.minioj.submission.Submission;
import com.example.minioj.submission.SubmissionCase;
import com.example.minioj.submission.SubmissionCompletion;
import com.example.minioj.submission.SubmissionCoordinator;
import com.example.minioj.submission.SubmissionMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class JudgeWorker {

    private static final Logger log = LoggerFactory.getLogger(JudgeWorker.class);

    private final SubmissionMapper submissionMapper;
    private final TestCaseMapper testCaseMapper;
    private final ProblemMapper problemMapper;
    private final SubmissionCoordinator coordinator;
    private final CodeRunner runner;
    private final JudgeProperties props;

    public JudgeWorker(SubmissionMapper submissionMapper,
                       TestCaseMapper testCaseMapper,
                       ProblemMapper problemMapper,
                       SubmissionCoordinator coordinator,
                       CodeRunner runner,
                       JudgeProperties props) {
        this.submissionMapper = submissionMapper;
        this.testCaseMapper = testCaseMapper;
        this.problemMapper = problemMapper;
        this.coordinator = coordinator;
        this.runner = runner;
        this.props = props;
    }

    public boolean judgeNext() {
        Optional<Claim> claimOpt = coordinator.claimNext();
        if (claimOpt.isEmpty()) {
            return false;
        }
        judge(claimOpt.get());
        return true;
    }

    public void judge(Claim claim) {
        long id = claim.submissionId();
        String token = claim.token();

        Submission submission = submissionMapper.selectById(id);
        if (submission == null) {
            return;
        }

        Problem problem = problemMapper.selectById(submission.getProblemId());
        List<TestCase> cases = problem == null
                ? List.of()
                : testCaseMapper.selectList(new LambdaQueryWrapper<TestCase>()
                        .eq(TestCase::getProblemId, problem.getId())
                        .orderByAsc(TestCase::getOrderNo)
                        .orderByAsc(TestCase::getId));
        int total = cases.size();

        AtomicBoolean tokenInvalid = new AtomicBoolean(false);
        ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "judge-heartbeat-" + id);
            t.setDaemon(true);
            return t;
        });
        heartbeat.scheduleAtFixedRate(() -> {
            try {
                if (!coordinator.heartbeat(id, token)) {
                    tokenInvalid.set(true);
                    log.warn("stale judge attempt heartbeat rejected, submissionId={}", id);
                }
            } catch (Exception e) {
                log.warn("heartbeat failed for submissionId={}: {}", id, e.getMessage());
            }
        }, props.getHeartbeatIntervalMs(), props.getHeartbeatIntervalMs(), TimeUnit.MILLISECONDS);

        try {
            List<SubmissionCase> executed = new ArrayList<>();
            int passed = 0;
            long totalTime = 0;
            long maxMemory = 0;
            Verdict overall;
            String compileOutput = "";

            if (problem == null) {
                complete(id, token, new SubmissionCompletion(Verdict.SE, 0, 0, 0, 0, "", List.of()));
                return;
            }

            try {
                CompileResult compile = runner.compile(id, token, submission.getLanguage(), submission.getSourceCode());
                compileOutput = truncate(compile.output(), props.getCompileOutputLimitChars());
                if (compile.dockerError()) {
                    overall = Verdict.SE;
                } else if (!compile.success()) {
                    overall = Verdict.CE;
                } else if (total == 0) {
                    overall = Verdict.SE;
                } else {
                    Verdict last = null;
                    for (int i = 0; i < total; i++) {
                        if (tokenInvalid.get()) {
                            log.warn("judge token invalidated, aborting attempt without result write, submissionId={}", id);
                            return;
                        }
                        TestCase tc = cases.get(i);
                        int caseNo = i + 1;
                        CaseRunResult r = runner.run(id, token, submission.getLanguage(),
                                problem.getTimeLimitMs(), problem.getMemoryLimitMb(), caseNo, tc.getInput());
                        boolean matched = OutputComparator.matches(tc.getExpectedOutput(), r.stdout());
                        Verdict verdict = VerdictDecider.decide(r.termination(), r.oomKilled(), r.exitCode(),
                                r.stderr(), matched, r.dockerError());
                        executed.add(toSubmissionCase(caseNo, verdict, r, tc));
                        if (verdict == Verdict.AC) {
                            passed++;
                        }
                        totalTime += r.timeMs();
                        maxMemory = Math.max(maxMemory, r.memoryKb());
                        last = verdict;
                        if (verdict != Verdict.AC) {
                            break;
                        }
                    }
                    overall = (passed == total) ? Verdict.AC : (last != null ? last : Verdict.SE);
                }
            } catch (RuntimeException e) {
                log.error("judge failed unexpectedly, submissionId={}", id, e);
                overall = Verdict.SE;
            }

            complete(id, token, new SubmissionCompletion(overall, passed, total, totalTime, maxMemory,
                    compileOutput, executed));
        } finally {
            heartbeat.shutdownNow();
            try {
                runner.cleanup(id, token);
            } catch (Exception e) {
                log.warn("cleanup failed for submissionId={}: {}", id, e.getMessage());
            }
        }
    }

    private SubmissionCase toSubmissionCase(int caseNo, Verdict verdict, CaseRunResult r, TestCase tc) {
        SubmissionCase sc = new SubmissionCase();
        sc.setCaseNo(caseNo);
        sc.setStatus(verdict.name());
        sc.setTimeMs((int) Math.min(r.timeMs(), Integer.MAX_VALUE));
        sc.setMemoryKb((int) Math.min(r.memoryKb(), Integer.MAX_VALUE));
        sc.setOutputPreview(Boolean.TRUE.equals(tc.getIsSample()) ? truncate(r.stdout(), 500) : null);
        return sc;
    }

    private void complete(long id, String token, SubmissionCompletion completion) {
        if (Thread.currentThread().isInterrupted()) {
            log.info("judge worker interrupted; leaving submissionId={} for stale recovery", id);
            return;
        }
        if (!coordinator.complete(id, token, completion)) {
            log.warn("stale judge attempt discarded, submissionId={}", id);
        }
    }

    static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        if (max <= 0 || s.length() <= max) {
            return s;
        }
        return s.substring(0, max);
    }
}
