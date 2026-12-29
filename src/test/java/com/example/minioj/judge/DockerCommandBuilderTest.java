package com.example.minioj.judge;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DockerCommandBuilderTest {

    private static Path dir() {
        return Path.of("D:/oj-work/7-tok");
    }

    private static String dirString() {
        return dir().toAbsolutePath().normalize().toString().replace('\\', '/');
    }

    @Test
    void heapLimitIs60PercentWithFloor64() {
        assertThat(DockerCommandBuilder.heapLimitMb(256)).isEqualTo(153);
        assertThat(DockerCommandBuilder.heapLimitMb(64)).isEqualTo(64);
        assertThat(DockerCommandBuilder.heapLimitMb(1024)).isEqualTo(614);
    }

    @Test
    void javaRunArgsEnforceSandboxAndHeap() {
        List<String> args = DockerCommandBuilder.runArgs("oj-run-7-tok-1", dir(), Language.JAVA, 256);

        assertThat(args).containsSubsequence(
                "--name", "oj-run-7-tok-1",
                "-i",
                "--network", "none",
                "--memory", "256m",
                "--memory-swap", "256m",
                "--cpus", "1",
                "--pids-limit", "64",
                "--pull", "never",
                "--user", "65534:65534",
                "--ulimit", "nofile=256:256",
                "--read-only",
                "--tmpfs", "/tmp:rw,noexec,nosuid,size=64m,mode=1777",
                "--cap-drop", "ALL",
                "--security-opt", "no-new-privileges",
                "-v", dirString() + ":/workspace:ro",
                "-w", "/workspace",
                "eclipse-temurin:17-jdk",
                "java", "-Xmx153M", "-XX:-UsePerfData", "-cp", "/workspace", "Main");
        assertThat(args.get(args.size() - 1)).isEqualTo("Main");
    }

    @Test
    void pythonRunArgsNoHeapFlag() {
        List<String> args = DockerCommandBuilder.runArgs("oj-run-7-tok-1", dir(), Language.PYTHON, 256);

        assertThat(args).containsSubsequence("python:3.12-slim", "python3", "-B", "main.py");
        assertThat(args.get(args.size() - 4)).isEqualTo("python:3.12-slim");
        assertThat(args.get(args.size() - 3)).isEqualTo("python3");
        assertThat(args.get(args.size() - 2)).isEqualTo("-B");
        assertThat(args.get(args.size() - 1)).isEqualTo("main.py");
        assertThat(args).noneMatch(a -> a.startsWith("-Xmx"));
    }

    @Test
    void compileArgsPerLanguage() {
        List<String> javaArgs = DockerCommandBuilder.compileArgs("oj-compile-7-tok", dir(), Language.JAVA);
        assertThat(javaArgs).containsSubsequence(
                "--rm",
                "--name", "oj-compile-7-tok",
                "--network", "none",
                "--memory", "512m",
                "--cpus", "1",
                "--pids-limit", "64",
                "--pull", "never",
                "--user", "65534:65534",
                "--ulimit", "nofile=256:256",
                "--read-only",
                "--tmpfs", "/tmp:rw,noexec,nosuid,size=64m,mode=1777",
                "-v", dirString() + ":/workspace:rw",
                "-w", "/workspace",
                "eclipse-temurin:17-jdk",
                "javac", "-encoding", "UTF-8", "Main.java");

        List<String> pythonArgs = DockerCommandBuilder.compileArgs("oj-compile-7-tok", dir(), Language.PYTHON);
        assertThat(pythonArgs).endsWith("python:3.12-slim", "python3", "-c",
                "compile(open('main.py', encoding='utf-8').read(), 'main.py', 'exec')");
    }
}
