package com.example.minioj.judge;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

@Component
public class DockerCodeRunner implements CodeRunner {

    private static final Logger log = LoggerFactory.getLogger(DockerCodeRunner.class);
    private static final int STDERR_KEEP_BYTES = 64 * 1024;
    private static final String[] DOCKER_ERROR_MARKERS = {
            "docker: ",
            "Cannot connect to the Docker daemon",
            "Error response from daemon",
            "Unable to find image",
            "pull access denied"
    };

    private final JudgeProperties props;
    private final ProcessStarter processStarter;

    @Autowired
    public DockerCodeRunner(JudgeProperties props) {
        this(props, (command, redirectErrorStream) -> new ProcessBuilder(command)
                .redirectErrorStream(redirectErrorStream)
                .start());
    }

    DockerCodeRunner(JudgeProperties props, ProcessStarter processStarter) {
        this.props = props;
        this.processStarter = processStarter;
    }

    @Override
    public CompileResult compile(long submissionId, String judgeToken, Language language, String sourceCode) {
        Path attemptDir = attemptDir(submissionId, judgeToken);
        String containerName = "oj-compile-" + submissionId + "-" + judgeToken;
        try {
            Files.createDirectories(attemptDir);
            Path sourceFile = attemptDir.resolve(language.sourceFileName());
            Files.writeString(sourceFile, sourceCode == null ? "" : sourceCode, StandardCharsets.UTF_8);
            grantContainerAccess(attemptDir, sourceFile);
        } catch (IOException e) {
            return new CompileResult(false, true, "无法准备编译目录: " + e.getMessage());
        }

        List<String> command = new ArrayList<>();
        command.add(props.getDockerBin());
        command.addAll(DockerCommandBuilder.compileArgs(containerName, attemptDir, language));
        Process process;
        try {
            process = processStarter.start(command, false);
        } catch (IOException e) {
            return new CompileResult(false, true, "无法启动 docker: " + e.getMessage());
        }

        BoundedText output = new BoundedText(props.getCompileOutputLimitChars());
        Thread outReader = pumpText(process.getInputStream(), output);
        Thread errReader = pumpText(process.getErrorStream(), output);

        boolean finished;
        boolean timedOut = false;
        try {
            finished = process.waitFor(props.getCompileTimeoutSeconds(), TimeUnit.SECONDS);
            if (!finished) {
                timedOut = true;
                killContainer(containerName);
                process.waitFor(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            killContainer(containerName);
            process.destroyForcibly();
            return new CompileResult(false, true, "编译被中断");
        }

        joinQuietly(outReader, 3000);
        joinQuietly(errReader, 3000);
        if (!finished) {
            process.destroyForcibly();
        }

        int exitCode = -1;
        if (finished) {
            try {
                exitCode = process.exitValue();
            } catch (IllegalThreadStateException ignored) {
                exitCode = -1;
            }
        }

        String text = output.text();
        if (timedOut && text.isEmpty()) {
            text = "编译超时";
        }
        boolean dockerError = exitCode == 125 && looksLikeDockerError(text);
        boolean success = finished && !dockerError && exitCode == 0;
        return new CompileResult(success, dockerError, text);
    }

    @Override
    public CaseRunResult run(long submissionId, String judgeToken, Language language,
                             int timeLimitMs, int memoryLimitMb, int caseNo, String input) {
        Path attemptDir = attemptDir(submissionId, judgeToken);
        String containerName = "oj-run-" + submissionId + "-" + judgeToken + "-" + caseNo;
        List<String> command = new ArrayList<>();
        command.add(props.getDockerBin());
        command.addAll(DockerCommandBuilder.runArgs(containerName, attemptDir, language, memoryLimitMb));

        Process process;
        try {
            process = processStarter.start(command, false);
        } catch (IOException e) {
            return new CaseRunResult(Termination.COMPLETED, false, -1, "", "", 0L, 0L, true);
        }

        long startNanos = System.nanoTime();
        long allowedMs = (long) Math.ceil(timeLimitMs * language.timeFactor());
        long outputLimitBytes = props.getOutputLimitBytes();
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        AtomicLong totalBytes = new AtomicLong();
        AtomicReference<Termination> stopReason = new AtomicReference<>();
        AtomicBoolean sawOom = new AtomicBoolean(false);
        AtomicBoolean killInFlight = new AtomicBoolean(false);
        Runnable requestKill = () -> {
            if (killInFlight.compareAndSet(false, true)) {
                Thread t = new Thread(() -> {
                    try {
                        killContainer(containerName);
                    } finally {
                        killInFlight.set(false);
                    }
                }, "judge-kill-" + containerName);
                t.setDaemon(true);
                t.start();
            }
        };

        Thread stdoutReader = new Thread(() -> {
            try (InputStream in = process.getInputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) != -1) {
                    long total = totalBytes.addAndGet(n);
                    int remaining = (int) Math.max(0L, outputLimitBytes - stdout.size());
                    if (remaining > 0) {
                        stdout.write(buf, 0, Math.min(n, remaining));
                    }
                    if (total > outputLimitBytes && stopReason.compareAndSet(null, Termination.OUTPUT_LIMIT)) {
                        requestKill.run();
                    }
                }
            } catch (IOException ignored) {
                // Stream closed while the container is being torn down.
            }
        }, "judge-stdout-" + containerName);
        stdoutReader.setDaemon(true);
        stdoutReader.start();

        Thread stderrReader = new Thread(() -> {
            try (InputStream in = process.getErrorStream()) {
                byte[] buf = new byte[4096];
                byte[] window = new byte[0];
                int n;
                while ((n = in.read(buf)) != -1) {
                    long total = totalBytes.addAndGet(n);
                    int remaining = (int) Math.max(0L, STDERR_KEEP_BYTES - stderr.size());
                    if (remaining > 0) {
                        stderr.write(buf, 0, Math.min(n, remaining));
                    }
                    byte[] combined = new byte[window.length + n];
                    System.arraycopy(window, 0, combined, 0, window.length);
                    System.arraycopy(buf, 0, combined, window.length, n);
                    String decoded = new String(combined, StandardCharsets.UTF_8);
                    if (decoded.contains("OutOfMemoryError") || decoded.contains("MemoryError")) {
                        sawOom.set(true);
                    }
                    int keep = Math.min(combined.length, 32);
                    window = Arrays.copyOfRange(combined, combined.length - keep, combined.length);
                    if (total > outputLimitBytes && stopReason.compareAndSet(null, Termination.OUTPUT_LIMIT)) {
                        requestKill.run();
                    }
                }
            } catch (IOException ignored) {
                // Stream closed while the container is being torn down.
            }
        }, "judge-stderr-" + containerName);
        stderrReader.setDaemon(true);
        stderrReader.start();

        Thread stdinWriter = new Thread(() -> {
            try (OutputStream os = process.getOutputStream()) {
                if (input != null && !input.isEmpty()) {
                    os.write(input.getBytes(StandardCharsets.UTF_8));
                }
                os.flush();
            } catch (IOException ignored) {
                // Process might have exited already.
            }
        }, "judge-stdin-" + containerName);
        stdinWriter.setDaemon(true);
        stdinWriter.start();

        ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "judge-watchdog-" + containerName);
            t.setDaemon(true);
            return t;
        });
        long graceMs = Math.max(0L, props.getRunTerminationGraceMs());
        long maxWaitMs = allowedMs + graceMs;
        ScheduledFuture<?> timeoutFuture = watchdog.scheduleAtFixedRate(() -> {
            if (!process.isAlive()) {
                return;
            }
            Termination reason = stopReason.get();
            if (reason == null) {
                if (stopReason.compareAndSet(null, Termination.TIMEOUT)) {
                    requestKill.run();
                }
            } else if (reason == Termination.TIMEOUT || reason == Termination.OUTPUT_LIMIT) {
                requestKill.run();
            }
        }, allowedMs, 500, TimeUnit.MILLISECONDS);

        boolean interrupted = false;
        try {
            try {
                boolean finished = process.waitFor(maxWaitMs, TimeUnit.MILLISECONDS);
                if (!finished) {
                    stopReason.compareAndSet(null, Termination.TIMEOUT);
                    killContainer(containerName);
                    process.destroyForcibly();
                    process.waitFor(2000, TimeUnit.MILLISECONDS);
                }
            } catch (InterruptedException e) {
                interrupted = true;
                Thread.currentThread().interrupt();
                stopReason.set(Termination.COMPLETED);
                requestKill.run();
                process.destroyForcibly();
            }
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;

            timeoutFuture.cancel(false);
            watchdog.shutdownNow();
            joinQuietly(stdoutReader, 5000);
            joinQuietly(stderrReader, 5000);
            joinQuietly(stdinWriter, 2000);

            InspectResult inspected = inspect(containerName);
            boolean dockerError = interrupted || inspected == null;
            boolean oomKilled = inspected != null && inspected.oomKilled();
            int exitCode = inspected != null ? inspected.exitCode() : -1;

            String stdoutText = new String(stdout.toByteArray(), StandardCharsets.UTF_8);
            String stderrText = new String(stderr.toByteArray(), StandardCharsets.UTF_8);
            if (sawOom.get() && !stderrText.contains("OutOfMemoryError") && !stderrText.contains("MemoryError")) {
                stderrText = stderrText + "\nOutOfMemoryError";
            }
            Termination termination = stopReason.get() == null ? Termination.COMPLETED : stopReason.get();
            return new CaseRunResult(termination, oomKilled, exitCode, stdoutText, stderrText,
                    elapsedMs, 0L, dockerError);
        } finally {
            timeoutFuture.cancel(false);
            watchdog.shutdownNow();
            removeContainer(containerName);
        }
    }

    @Override
    public void cleanup(long submissionId, String judgeToken) {
        Path attemptDir = attemptDir(submissionId, judgeToken);
        if (!Files.exists(attemptDir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(attemptDir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    log.warn("无法删除判题目录文件 {}: {}", p, e.getMessage());
                }
            });
        } catch (IOException e) {
            log.warn("清理判题目录失败 {}: {}", attemptDir, e.getMessage());
        }
    }

    private Path attemptDir(long submissionId, String judgeToken) {
        return Paths.get(props.getWorkDir()).toAbsolutePath().normalize()
                .resolve(submissionId + "-" + judgeToken);
    }

    private void grantContainerAccess(Path dir, Path sourceFile) {
        try {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxrwxrwx"));
            Files.setPosixFilePermissions(sourceFile, PosixFilePermissions.fromString("rw-rw-rw-"));
        } catch (IOException | UnsupportedOperationException e) {
            dir.toFile().setReadable(true, false);
            dir.toFile().setWritable(true, false);
            dir.toFile().setExecutable(true, false);
            sourceFile.toFile().setReadable(true, false);
            sourceFile.toFile().setWritable(true, false);
        }
    }

    private Thread pumpText(InputStream in, BoundedText sink) {
        Thread t = new Thread(() -> {
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                char[] buf = new char[4096];
                int n;
                while ((n = reader.read(buf)) != -1) {
                    sink.append(buf, n);
                }
            } catch (IOException ignored) {
                // Stream closed.
            }
        }, "judge-compile-output");
        t.setDaemon(true);
        t.start();
        return t;
    }

    private boolean looksLikeDockerError(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (String marker : DOCKER_ERROR_MARKERS) {
            if (text.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private InspectResult inspect(String containerName) {
        Process p = null;
        try {
            p = processStarter.start(List.of(props.getDockerBin(), "inspect", "--format",
                    "{{.State.OOMKilled}}|{{.State.ExitCode}}", containerName), true);
            if (!p.waitFor(5, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return null;
            }
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            if (p.exitValue() != 0) {
                return null;
            }
            String[] parts = out.split("\\|");
            if (parts.length != 2) {
                return null;
            }
            boolean oom = Boolean.parseBoolean(parts[0].trim());
            int exit = Integer.parseInt(parts[1].trim());
            return new InspectResult(oom, exit);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (p != null) {
                p.destroyForcibly();
            }
            return null;
        } catch (Exception e) {
            if (p != null) {
                p.destroyForcibly();
            }
            return null;
        }
    }

    private void killContainer(String containerName) {
        try {
            Process p = processStarter.start(List.of(props.getDockerBin(), "kill", containerName), true);
            if (!p.waitFor(5, TimeUnit.SECONDS)) {
                p.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.debug("docker kill 失败 {}: {}", containerName, e.getMessage());
        }
    }

    private void removeContainer(String containerName) {
        try {
            Process p = processStarter.start(List.of(props.getDockerBin(), "rm", "-f", containerName), true);
            if (!p.waitFor(5, TimeUnit.SECONDS)) {
                p.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.debug("docker rm 失败 {}: {}", containerName, e.getMessage());
        }
    }

    private void joinQuietly(Thread thread, long timeoutMs) {
        try {
            thread.join(timeoutMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private record InspectResult(boolean oomKilled, int exitCode) {
    }

    @FunctionalInterface
    interface ProcessStarter {
        Process start(List<String> command, boolean redirectErrorStream) throws IOException;
    }

    private static final class BoundedText {
        private final int maxChars;
        private final StringBuilder sb = new StringBuilder();

        private BoundedText(int maxChars) {
            this.maxChars = Math.max(0, maxChars);
        }

        synchronized void append(char[] buf, int len) {
            int remaining = maxChars - sb.length();
            if (remaining > 0) {
                sb.append(buf, 0, Math.min(remaining, len));
            }
        }

        synchronized String text() {
            return sb.toString();
        }
    }
}
