package com.example.minioj.submission;

import com.example.minioj.judge.JudgeProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Lightweight per-instance guard against runaway submission floods and unbounded per-user queues.
 */
@Component
public class SubmissionQuotaGuard {

    private static final long WINDOW_MS = 60_000L;

    private final JudgeProperties props;
    private final ConcurrentHashMap<Long, Window> windows = new ConcurrentHashMap<>();

    public SubmissionQuotaGuard(JudgeProperties props) {
        this.props = props;
    }

    public void check(long userId, LongSupplier activeCountSupplier) {
        int rateLimit = props.getSubmissionRatePerMinute();
        long now = System.currentTimeMillis();
        if (rateLimit > 0) {
            Window window = windows.computeIfAbsent(userId, k -> new Window(now));
            synchronized (window) {
                if (now - window.startMs >= WINDOW_MS) {
                    window.startMs = now;
                    window.count = 0;
                }
                if (window.count >= rateLimit) {
                    throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "提交过于频繁，请稍后再试");
                }
            }
        }

        int maxQueued = props.getMaxQueuedPerUser();
        if (maxQueued > 0) {
            long active = activeCountSupplier.getAsLong();
            if (active >= maxQueued) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "排队中的提交过多，请稍后再试");
            }
        }

        if (rateLimit > 0) {
            Window window = windows.get(userId);
            if (window != null) {
                synchronized (window) {
                    window.count++;
                }
            }
        }
        if (windows.size() > 10_000) {
            windows.entrySet().removeIf(e -> now - e.getValue().startMs >= WINDOW_MS);
        }
    }

    private static final class Window {
        private long startMs;
        private int count;

        private Window(long startMs) {
            this.startMs = startMs;
        }
    }
}
