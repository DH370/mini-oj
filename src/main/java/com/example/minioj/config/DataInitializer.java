package com.example.minioj.config;

import com.example.minioj.problem.Difficulty;
import com.example.minioj.problem.Problem;
import com.example.minioj.problem.ProblemForm;
import com.example.minioj.problem.ProblemMapper;
import com.example.minioj.problem.ProblemService;
import com.example.minioj.problem.TestCaseForm;
import com.example.minioj.user.Role;
import com.example.minioj.user.User;
import com.example.minioj.user.UserMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Component
public class DataInitializer implements CommandLineRunner {

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final String adminPassword;
    private final ProblemMapper problemMapper;
    private final ProblemService problemService;

    public DataInitializer(UserMapper userMapper,
                           PasswordEncoder passwordEncoder,
                           @Value("${oj.admin-password}") String adminPassword,
                           ProblemMapper problemMapper,
                           ProblemService problemService) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.adminPassword = adminPassword;
        this.problemMapper = problemMapper;
        this.problemService = problemService;
    }

    @Override
    public void run(String... args) {
        if (userMapper.findByUsername("admin") == null) {
            User admin = new User();
            admin.setUsername("admin");
            admin.setPasswordHash(passwordEncoder.encode(adminPassword));
            admin.setRole(Role.ADMIN);
            admin.setCreatedAt(LocalDateTime.now());
            userMapper.insert(admin);
        }
        if (problemMapper.selectCount(null) == 0) {
            seedProblem("A+B Problem", "输入两个整数 a、b，输出它们的和。",
                    "1 2", "3", true, "100 200", "300");
            seedProblem("最大值", "输入第一行一个整数 n，第二行 n 个整数，输出其中最大的一个。",
                    "3\n1 5 2", "5", true, "4\n-1 -5 -2 -9", "-1");
        }
    }

    private void seedProblem(String title, String description,
                             String sampleInput, String sampleOutput, boolean sampleIsSample,
                             String hiddenInput, String hiddenOutput) {
        ProblemForm form = new ProblemForm();
        form.setTitle(title);
        form.setDescription(description);
        form.setDifficulty(Difficulty.EASY);
        form.setTimeLimitMs(1000);
        form.setMemoryLimitMb(256);
        form.setIsPublic(true);
        form.setFirstInput(sampleInput);
        form.setFirstExpectedOutput(sampleOutput);
        form.setFirstIsSample(sampleIsSample);
        Problem problem = problemService.create(form);

        TestCaseForm hidden = new TestCaseForm();
        hidden.setInput(hiddenInput);
        hidden.setExpectedOutput(hiddenOutput);
        hidden.setIsSample(false);
        hidden.setOrderNo(2);
        problemService.addCase(problem.getId(), hidden);
    }
}
