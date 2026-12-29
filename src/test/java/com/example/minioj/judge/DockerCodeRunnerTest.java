package com.example.minioj.judge;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class DockerCodeRunnerTest {

    @Test
    @Timeout(10)
    void hangingRunIsForciblyTerminatedAfterGracePeriod(@TempDir Path tempDir) throws Exception {
        JudgeProperties props = new JudgeProperties();
        props.setWorkDir(tempDir.toString());
        props.setRunTerminationGraceMs(200);

        FakeProcess hanging = new FakeProcess(true, 137, "", "");
        AtomicInteger killCommands = new AtomicInteger();
        DockerCodeRunner.ProcessStarter starter = (command, redirectErrorStream) -> {
            if (command.contains("run")) {
                return hanging;
            }
            if (command.contains("inspect")) {
                return new FakeProcess(false, 0, "false|137\n", "");
            }
            if (command.contains("kill")) {
                killCommands.incrementAndGet();
                return new FakeProcess(false, 0, "", "");
            }
            return new FakeProcess(false, 0, "", "");
        };

        DockerCodeRunner runner = new DockerCodeRunner(props, starter);
        long start = System.nanoTime();
        CaseRunResult result = runner.run(1L, "tok", Language.JAVA, 50, 256, 1, "");
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

        assertThat(result.termination()).isEqualTo(Termination.TIMEOUT);
        assertThat(result.dockerError()).isFalse();
        assertThat(hanging.isAlive()).isFalse();
        assertThat(killCommands.get()).isGreaterThanOrEqualTo(1);
        assertThat(elapsedMs).isLessThan(5000L);
    }

    @Test
    @Timeout(10)
    void outputLimitReasonIsNotOverwrittenByTimeoutRetries(@TempDir Path tempDir) throws Exception {
        JudgeProperties props = new JudgeProperties();
        props.setWorkDir(tempDir.toString());
        props.setOutputLimitBytes(100);
        props.setRunTerminationGraceMs(250);

        FakeProcess hanging = new FakeProcess(true, 137, "x".repeat(1000), "");
        DockerCodeRunner.ProcessStarter starter = (command, redirectErrorStream) -> {
            if (command.contains("run")) {
                return hanging;
            }
            if (command.contains("inspect")) {
                return new FakeProcess(false, 0, "false|137\n", "");
            }
            return new FakeProcess(false, 0, "", "");
        };

        DockerCodeRunner runner = new DockerCodeRunner(props, starter);
        long start = System.nanoTime();
        CaseRunResult result = runner.run(1L, "tok", Language.JAVA, 20, 256, 1, "");
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

        assertThat(result.termination()).isEqualTo(Termination.OUTPUT_LIMIT);
        assertThat(result.dockerError()).isFalse();
        assertThat(hanging.isAlive()).isFalse();
        assertThat(elapsedMs).isLessThan(5000L);
    }

    private static final class FakeProcess extends Process {

        private final InputStream stdin;
        private final InputStream stdout;
        private final InputStream stderr;
        private final OutputStream sink = new ByteArrayOutputStream();
        private final CountDownLatch done = new CountDownLatch(1);
        private final int exitCode;
        private volatile boolean alive;

        private FakeProcess(boolean alive, int exitCode, String stdout, String stderr) {
            this.alive = alive;
            this.exitCode = exitCode;
            this.stdin = new ByteArrayInputStream(new byte[0]);
            this.stdout = new ByteArrayInputStream(stdout.getBytes(StandardCharsets.UTF_8));
            this.stderr = new ByteArrayInputStream(stderr.getBytes(StandardCharsets.UTF_8));
            if (!alive) {
                done.countDown();
            }
        }

        @Override
        public OutputStream getOutputStream() {
            return sink;
        }

        @Override
        public InputStream getInputStream() {
            return stdout;
        }

        @Override
        public InputStream getErrorStream() {
            return stderr;
        }

        @Override
        public int waitFor() throws InterruptedException {
            done.await();
            return exitCode;
        }

        @Override
        public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
            return done.await(timeout, unit);
        }

        @Override
        public int exitValue() {
            if (alive) {
                throw new IllegalThreadStateException("still running");
            }
            return exitCode;
        }

        @Override
        public void destroy() {
            terminate();
        }

        @Override
        public Process destroyForcibly() {
            terminate();
            return this;
        }

        @Override
        public boolean isAlive() {
            return alive;
        }

        private void terminate() {
            alive = false;
            done.countDown();
        }
    }
}
