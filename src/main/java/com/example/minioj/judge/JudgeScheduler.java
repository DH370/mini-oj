package com.example.minioj.judge;

import com.example.minioj.submission.Claim;
import com.example.minioj.submission.SubmissionCoordinator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

@Component
@ConditionalOnProperty(prefix = "oj.judge", name = "enabled", havingValue = "true", matchIfMissing = true)
public class JudgeScheduler {

    private static final Logger log = LoggerFactory.getLogger(JudgeScheduler.class);

    private final JudgeWorker worker;
    private final SubmissionCoordinator coordinator;
    private final JudgeProperties props;
    private final AtomicInteger active = new AtomicInteger();
    private final ExecutorService executor;
    private volatile boolean shuttingDown;

    public JudgeScheduler(JudgeWorker worker, SubmissionCoordinator coordinator, JudgeProperties props) {
        this.worker = worker;
        this.coordinator = coordinator;
        this.props = props;
        if (props.getStaleTimeoutMs() <= props.getHeartbeatIntervalMs() * 2) {
            log.warn("stale-timeout-ms({}) 不应小于等于两倍心跳间隔({})，可能导致正常判题被误回收",
                    props.getStaleTimeoutMs(), props.getHeartbeatIntervalMs());
        }
        AtomicInteger counter = new AtomicInteger();
        int threads = Math.max(1, props.getThreads());
        this.executor = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "judge-worker-" + counter.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    @Scheduled(fixedDelayString = "${oj.judge.poll-interval-ms:1000}")
    public void poll() {
        int limit = Math.max(1, props.getThreads());
        while (!shuttingDown && active.get() < limit) {
            Optional<Claim> claimOpt;
            try {
                claimOpt = coordinator.claimNext();
            } catch (Exception e) {
                log.warn("claimNext failed: {}", e.getMessage());
                break;
            }
            if (claimOpt.isEmpty()) {
                break;
            }
            Claim claim = claimOpt.get();
            active.incrementAndGet();
            try {
                executor.submit(() -> {
                    try {
                        worker.judge(claim);
                    } catch (Exception e) {
                        log.error("judge failed for submissionId={}", claim.submissionId(), e);
                    } finally {
                        active.decrementAndGet();
                    }
                });
            } catch (RuntimeException e) {
                active.decrementAndGet();
                log.error("could not dispatch submissionId={}: {}", claim.submissionId(), e.getMessage());
                break;
            }
        }
    }

    @Scheduled(fixedDelayString = "${oj.judge.recovery-interval-ms:30000}")
    public void recover() {
        try {
            coordinator.recoverStale();
        } catch (Exception e) {
            log.warn("stale judge recovery failed: {}", e.getMessage());
        }
    }

    public int activeCount() {
        return active.get();
    }

    @jakarta.annotation.PreDestroy
    public void shutdown() {
        shuttingDown = true;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)) {
                executor.shutdownNow();
                if (!executor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    log.warn("judge worker executor did not terminate after interruption");
                }
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
