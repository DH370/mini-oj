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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

@Component
public class DataInitializer implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);
    static final String DEFAULT_ADMIN_PASSWORD = "admin123";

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
        if (adminPassword == null || adminPassword.isBlank()) {
            throw new IllegalStateException("OJ_ADMIN_PASSWORD 不能为空");
        }
        if (adminPassword.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("OJ_ADMIN_PASSWORD 的 UTF-8 编码不能超过 72 字节");
        }
        User existingAdmin = userMapper.findByUsername("admin");
        if (existingAdmin == null) {
            User admin = new User();
            admin.setUsername("admin");
            admin.setPasswordHash(passwordEncoder.encode(adminPassword));
            admin.setRole(Role.ADMIN);
            admin.setCreatedAt(LocalDateTime.now());
            boolean created = false;
            try {
                userMapper.insert(admin);
                created = true;
            } catch (DuplicateKeyException e) {
                log.info("检测到其他实例并发创建了 admin 账号，跳过重复插入");
            }
            if (created && DEFAULT_ADMIN_PASSWORD.equals(adminPassword)) {
                log.warn("已创建默认管理员 admin，密码为默认值；请设置 OJ_ADMIN_PASSWORD 并重启以更新密码");
            }
        } else if (adminPassword != null && !DEFAULT_ADMIN_PASSWORD.equals(adminPassword)
                && !passwordEncoder.matches(adminPassword, existingAdmin.getPasswordHash())) {
            existingAdmin.setPasswordHash(passwordEncoder.encode(adminPassword));
            userMapper.updateById(existingAdmin);
            log.info("已根据 OJ_ADMIN_PASSWORD 更新管理员 admin 的密码");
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
