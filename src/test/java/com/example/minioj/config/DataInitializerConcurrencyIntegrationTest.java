package com.example.minioj.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class DataInitializerConcurrencyIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataInitializer dataInitializer;

    @BeforeEach
    void wipe() {
        jdbc.update("DELETE FROM submission_cases");
        jdbc.update("DELETE FROM submissions");
        jdbc.update("DELETE FROM test_cases");
        jdbc.update("DELETE FROM problems");
        jdbc.update("DELETE FROM users");
    }

    @Test
    @Timeout(40)
    void concurrentStartupOnEmptyDatabaseSeedsExactlyOneAdminAndTwoProblems() throws Exception {
        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();

        try {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        go.await();
                        dataInitializer.run();
                    } catch (Throwable t) {
                        errors.add(t);
                    }
                });
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(35, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(errors).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE username = 'admin'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM problems", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM test_cases", Integer.class)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT problem_id) FROM test_cases", Integer.class)).isEqualTo(2);
    }
}
