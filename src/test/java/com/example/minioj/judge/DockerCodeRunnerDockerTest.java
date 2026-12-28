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
}
