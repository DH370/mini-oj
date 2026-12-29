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
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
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

    @Test
    @Timeout(10)
    void oleWinsEvenWhenTimeoutTriggeredFirst(@TempDir Path tempDir) {
        JudgeProperties props = new JudgeProperties();
        props.setWorkDir(tempDir.toString());
        props.setOutputLimitBytes(100);
        props.setRunTerminationGraceMs(400);

        FakeProcess slowStdoutHanging = new FakeProcess(true, 137, "x".repeat(1000), "", 180);
        DockerCodeRunner.ProcessStarter starter = (command, redirectErrorStream) -> {
            if (command.contains("run")) {
                return slowStdoutHanging;
            }
            if (command.contains("inspect")) {
                return new FakeProcess(false, 0, "false|137\n", "");
            }
            return new FakeProcess(false, 0, "", "");
        };

        DockerCodeRunner runner = new DockerCodeRunner(props, starter);
        CaseRunResult result = runner.run(1L, "tok", Language.JAVA, 20, 256, 1, "");

        assertThat(result.termination()).isEqualTo(Termination.OUTPUT_LIMIT);
    }

    @Test
    void compileExecutableNotFoundIsDockerError(@TempDir Path tempDir) {
        JudgeProperties props = new JudgeProperties();
        props.setWorkDir(tempDir.toString());
        DockerCodeRunner.ProcessStarter starter = (command, redirectErrorStream) ->
                new FakeProcess(false, 127, "", "docker: Error response from daemon: executable file not found in $PATH\n");

        CompileResult result = new DockerCodeRunner(props, starter)
                .compile(1L, "tok", Language.PYTHON, "print(1)");

        assertThat(result.success()).isFalse();
        assertThat(result.dockerError()).isTrue();
    }

    @Test
    void cleanupRemovesOnlyOldAttemptDirs(@TempDir Path tempDir) throws Exception {
        Path root = tempDir.resolve("judge-work");
        Path oldAttempt = root.resolve("1-550e8400e29b41d4a716446655440000");
        Path freshAttempt = root.resolve("2-550e8400e29b41d4a716446655440001");
        Path unrelated = root.resolve("keep-me");
        Files.createDirectories(oldAttempt);
        Files.createDirectories(freshAttempt);
        Files.createDirectories(unrelated);
        Files.writeString(oldAttempt.resolve("Main.java"), "class Main {}");
        long now = System.currentTimeMillis();
        Files.setLastModifiedTime(oldAttempt, FileTime.fromMillis(now - 3L * 3600 * 1000));
        Files.setLastModifiedTime(freshAttempt, FileTime.fromMillis(now));
        Files.setLastModifiedTime(unrelated, FileTime.fromMillis(now - 3L * 3600 * 1000));

        JudgeProperties props = new JudgeProperties();
        props.setWorkDir(root.toString());
        new DockerCodeRunner(props).cleanupWorkDirsOlderThan(now - 2L * 3600 * 1000);

        assertThat(Files.exists(oldAttempt)).isFalse();
        assertThat(Files.exists(freshAttempt)).isTrue();
        assertThat(Files.exists(unrelated)).isTrue();
    }

    @Test
    @Timeout(10)
    void timeoutFlagDoesNotOverwriteCleanZeroExitWithinGrace(@TempDir Path tempDir) {
        JudgeProperties props = new JudgeProperties();
        props.setWorkDir(tempDir.toString());
        props.setRunTerminationGraceMs(3000);

        // allowedMs = 40 * 2 = 80ms; container exits 0 at ~160ms, before watchdog retries kill again.
        FakeProcess exitsCleanlyAfterTimeoutTick = new FakeProcess(160, 0, "3\n", "");
        DockerCodeRunner.ProcessStarter starter = (command, redirectErrorStream) -> {
            if (command.contains("run")) {
                return exitsCleanlyAfterTimeoutTick;
            }
            if (command.contains("inspect")) {
                return new FakeProcess(false, 0, "false|0\n", "");
            }
            return new FakeProcess(false, 0, "", "");
        };

        CaseRunResult result = new DockerCodeRunner(props, starter)
                .run(1L, "tok", Language.JAVA, 40, 256, 1, "1 2\n");

        assertThat(result.termination()).isEqualTo(Termination.COMPLETED);
        assertThat(result.exitCode()).isZero();
        assertThat(result.dockerError()).isFalse();
    }

    @Test
    @Timeout(10)
    void runInfraDockerErrorIsDockerErrorWhileUserExit127IsNot(@TempDir Path tempDir) {
        JudgeProperties props = new JudgeProperties();
        props.setWorkDir(tempDir.toString());

        DockerCodeRunner.ProcessStarter infraStarter = (command, redirectErrorStream) -> {
            if (command.contains("run")) {
                return new FakeProcess(false, 127, "", "docker: Error response from daemon: OCI runtime create failed\n");
            }
            if (command.contains("inspect")) {
                return new FakeProcess(false, 0, "false|127\n", "");
            }
            return new FakeProcess(false, 0, "", "");
        };
        CaseRunResult infra = new DockerCodeRunner(props, infraStarter)
                .run(1L, "t1", Language.PYTHON, 1000, 256, 1, "");
        assertThat(infra.dockerError()).isTrue();
        assertThat(infra.exitCode()).isEqualTo(127);

        DockerCodeRunner.ProcessStarter userStarter = (command, redirectErrorStream) -> {
            if (command.contains("run")) {
                return new FakeProcess(false, 127, "", "sh: 1: mycmd: not found\n");
            }
            if (command.contains("inspect")) {
                return new FakeProcess(false, 0, "false|127\n", "");
            }
            return new FakeProcess(false, 0, "", "");
        };
        CaseRunResult userErr = new DockerCodeRunner(props, userStarter)
                .run(1L, "t2", Language.PYTHON, 1000, 256, 1, "");
        assertThat(userErr.dockerError()).isFalse();
        assertThat(VerdictDecider.decide(userErr.termination(), userErr.oomKilled(), userErr.exitCode(),
                userErr.stderr(), false, userErr.dockerError())).isEqualTo(Verdict.RE);
    }

    @Test
    @Timeout(15)
    void interruptedRunKeepsCleanFlagDuringCleanupAndRestoresBeforeReturn(@TempDir Path tempDir) throws Exception {
        JudgeProperties props = new JudgeProperties();
        props.setWorkDir(tempDir.toString());

        FakeProcess hanging = new FakeProcess(true, 137, "", "");
        AtomicInteger inspectAndRmCount = new AtomicInteger();
        DockerCodeRunner.ProcessStarter starter = (command, redirectErrorStream) -> {
            if (command.contains("run")) {
                return hanging;
            }
            if (command.contains("inspect")) {
                FakeProcess p = new FakeProcess(false, 0, "false|137\n", "");
                p.beforeTimedWait = () -> {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new IllegalStateException("interrupt flag set before inspect");
                    }
                };
                inspectAndRmCount.incrementAndGet();
                return p;
            }
            FakeProcess p = new FakeProcess(false, 0, "", "");
            if (command.contains("rm")) {
                p.beforeTimedWait = () -> {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new IllegalStateException("interrupt flag set before rm");
                    }
                };
                inspectAndRmCount.incrementAndGet();
            }
            return p;
        };

        DockerCodeRunner runner = new DockerCodeRunner(props, starter);
        java.util.concurrent.atomic.AtomicReference<CaseRunResult> ref = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<Throwable> errorRef = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean flagAfterRun = new java.util.concurrent.atomic.AtomicBoolean();
        Thread worker = new Thread(() -> {
            try {
                ref.set(runner.run(1L, "tok-int", Language.PYTHON, 1000, 256, 1, ""));
            } catch (Throwable t) {
                errorRef.set(t);
            } finally {
                flagAfterRun.set(Thread.currentThread().isInterrupted());
            }
        });
        worker.start();
        Thread.sleep(150);
        worker.interrupt();
        worker.join(8000);

        assertThat(worker.isAlive()).isFalse();
        assertThat(errorRef.get()).isNull();
        assertThat(ref.get()).isNotNull();
        assertThat(ref.get().dockerError()).isTrue();
        assertThat(flagAfterRun.get()).isTrue();
        assertThat(inspectAndRmCount.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    @Timeout(10)
    void compileTimeoutRemovesCompileContainer(@TempDir Path tempDir) {
        JudgeProperties props = new JudgeProperties();
        props.setWorkDir(tempDir.toString());
        props.setCompileTimeoutSeconds(1);

        FakeProcess hanging = new FakeProcess(true, 1, "", "");
        hanging.immediateTimeout = true;
        java.util.concurrent.atomic.AtomicBoolean compileRmCalled = new java.util.concurrent.atomic.AtomicBoolean();
        DockerCodeRunner.ProcessStarter starter = (command, redirectErrorStream) -> {
            if (command.contains("run")) {
                return hanging;
            }
            if (command.contains("kill") || command.contains("rm")) {
                if (command.contains("rm")) {
                    compileRmCalled.set(true);
                }
                hanging.alive = false;
            }
            return new FakeProcess(false, 0, "", "");
        };

        CompileResult result = new DockerCodeRunner(props, starter)
                .compile(7L, "tokc", Language.PYTHON, "x=1");
        assertThat(result.success()).isFalse();
        assertThat(compileRmCalled.get()).isTrue();
    }

    private static final class FakeProcess extends Process {

        private final InputStream stdin;
        private final InputStream stdout;
        private final InputStream stderr;
        private final OutputStream sink = new ByteArrayOutputStream();
        private final CountDownLatch done = new CountDownLatch(1);
        private final int exitCode;
        private volatile boolean alive;
        private boolean firstReadPending;
        private volatile Runnable beforeTimedWait;
        private boolean immediateTimeout;

        private FakeProcess(boolean alive, int exitCode, String stdout, String stderr) {
            this(alive, exitCode, stdout, stderr, 0);
        }

        private FakeProcess(long exitAfterMs, int exitCode, String stdout, String stderr) {
            this(true, exitCode, stdout, stderr, 0);
            Thread t = new Thread(() -> {
                try {
                    Thread.sleep(exitAfterMs);
                } catch (InterruptedException e) {
                    return;
                }
                terminate();
            });
            t.setDaemon(true);
            t.start();
        }

        private FakeProcess(boolean alive, int exitCode, String stdout, String stderr, long stdoutDelayMs) {
            this.alive = alive;
            this.exitCode = exitCode;
            this.stdin = new ByteArrayInputStream(new byte[0]);
            this.stderr = new ByteArrayInputStream(stderr.getBytes(StandardCharsets.UTF_8));
            this.firstReadPending = stdoutDelayMs > 0;
            InputStream rawOut = new ByteArrayInputStream(stdout.getBytes(StandardCharsets.UTF_8));
            this.stdout = new java.io.FilterInputStream(rawOut) {
                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                    if (firstReadPending) {
                        firstReadPending = false;
                        try {
                            Thread.sleep(180);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    return super.read(b, off, len);
                }
            };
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
            if (beforeTimedWait != null) {
                beforeTimedWait.run();
            }
            if (immediateTimeout) {
                return false;
            }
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
