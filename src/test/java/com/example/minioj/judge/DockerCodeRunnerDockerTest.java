package com.example.minioj.judge;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "oj.docker.it", matches = "true")
class DockerCodeRunnerDockerTest {

    @Autowired
    private CodeRunner runner;

    @Test
    void javaCompilesAndRunsInDocker() {
        long id = 9001L;
        String token = "it" + System.nanoTime();
        try {
            String source = """
                    import java.util.*;
                    public class Main {
                        public static void main(String[] args) {
                            Scanner s = new Scanner(System.in);
                            System.out.println(s.nextInt() + s.nextInt());
                        }
                    }
                    """;
            CompileResult compile = runner.compile(id, token, Language.JAVA, source);
            assertThat(compile.success()).isTrue();
            assertThat(compile.dockerError()).isFalse();

            CaseRunResult run = runner.run(id, token, Language.JAVA, 2000, 256, 1, "1 2\n");
            assertThat(run.dockerError()).isFalse();
            assertThat(run.termination()).isEqualTo(Termination.COMPLETED);
            assertThat(run.exitCode()).isEqualTo(0);
            assertThat(run.stdout().trim()).isEqualTo("3");
        } finally {
            runner.cleanup(id, token);
        }
    }

    @Test
    void pythonCompilesAndRunsInDocker() {
        long id = 9002L;
        String token = "it" + System.nanoTime();
        try {
            String source = "a, b = map(int, input().split())\nprint(a + b)\n";
            CompileResult compile = runner.compile(id, token, Language.PYTHON, source);
            assertThat(compile.success()).isTrue();
            assertThat(compile.dockerError()).isFalse();

            CaseRunResult run = runner.run(id, token, Language.PYTHON, 2000, 256, 1, "1 2\n");
            assertThat(run.dockerError()).isFalse();
            assertThat(run.termination()).isEqualTo(Termination.COMPLETED);
            assertThat(run.exitCode()).isEqualTo(0);
            assertThat(run.stdout().trim()).isEqualTo("3");
        } finally {
            runner.cleanup(id, token);
        }
    }

    @Test
    void slowProgramIsTerminatedAsTimeout() {
        long id = 9003L;
        String token = "it" + System.nanoTime();
        try {
            String source = """
                    public class Main {
                        public static void main(String[] args) throws Exception {
                            Thread.sleep(10000);
                        }
                    }
                    """;
            CompileResult compile = runner.compile(id, token, Language.JAVA, source);
            assertThat(compile.success()).isTrue();

            long start = System.nanoTime();
            CaseRunResult run = runner.run(id, token, Language.JAVA, 200, 256, 1, "");
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
            assertThat(run.termination()).isEqualTo(Termination.TIMEOUT);
            assertThat(run.dockerError()).isFalse();
            assertThat(elapsedMs).isLessThan(8000L);
        } finally {
            runner.cleanup(id, token);
        }
    }

    @Test
    void outputFloodIsTerminatedAsOutputLimit() {
        long id = 9004L;
        String token = "it" + System.nanoTime();
        try {
            String source = """
                    public class Main {
                        public static void main(String[] args) {
                            while (true) {
                                System.out.println("xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx");
                            }
                        }
                    }
                    """;
            CompileResult compile = runner.compile(id, token, Language.JAVA, source);
            assertThat(compile.success()).isTrue();

            long start = System.nanoTime();
            CaseRunResult run = runner.run(id, token, Language.JAVA, 5000, 256, 1, "");
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
            assertThat(run.termination()).isEqualTo(Termination.OUTPUT_LIMIT);
            assertThat(run.dockerError()).isFalse();
            assertThat(elapsedMs).isLessThan(8000L);
        } finally {
            runner.cleanup(id, token);
        }
    }

    @Test
    void runWorkspaceIsReadOnlyButTmpIsWritable() {
        long id = 9005L;
        String token = "it" + System.nanoTime();
        try {
            String source = """
                    import java.nio.file.*;
                    public class Main {
                        public static void main(String[] args) throws Exception {
                            try {
                                Files.writeString(Path.of("/workspace/hack.txt"), "x");
                                System.out.println("writable");
                            } catch (Exception e) {
                                System.out.println("blocked");
                            }
                            Files.writeString(Path.of("/tmp/ok.txt"), "x");
                            System.out.println("tmp-ok");
                        }
                    }
                    """;
            CompileResult compile = runner.compile(id, token, Language.JAVA, source);
            assertThat(compile.success()).isTrue();

            CaseRunResult run = runner.run(id, token, Language.JAVA, 2000, 256, 1, "");
            assertThat(run.dockerError()).isFalse();
            assertThat(run.exitCode()).isEqualTo(0);
            assertThat(run.stdout()).contains("blocked").contains("tmp-ok");
        } finally {
            runner.cleanup(id, token);
        }
    }
}
