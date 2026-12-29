package com.example.minioj.problem;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class ProblemService {

    private static final int MAX_TESTCASE_DATA_CHARS = 1_000_000;

    private final ProblemMapper problemMapper;
    private final TestCaseMapper testCaseMapper;

    public ProblemService(ProblemMapper problemMapper, TestCaseMapper testCaseMapper) {
        this.problemMapper = problemMapper;
        this.testCaseMapper = testCaseMapper;
    }

    public List<Problem> listPublic() {
        return problemMapper.selectList(new LambdaQueryWrapper<Problem>()
                .eq(Problem::getIsPublic, true)
                .eq(Problem::getIsDeleted, false)
                .orderByAsc(Problem::getId));
    }

    public List<Problem> listAllForAdmin() {
        return problemMapper.selectList(new LambdaQueryWrapper<Problem>()
                .orderByAsc(Problem::getId));
    }

    public Problem getForView(long id, boolean admin) {
        Problem problem = problemMapper.selectById(id);
        if (problem == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (!admin && (!Boolean.TRUE.equals(problem.getIsPublic()) || Boolean.TRUE.equals(problem.getIsDeleted()))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return problem;
    }

    public List<TestCase> sampleCases(long problemId) {
        return testCaseMapper.selectList(new LambdaQueryWrapper<TestCase>()
                .eq(TestCase::getProblemId, problemId)
                .eq(TestCase::getIsSample, true)
                .orderByAsc(TestCase::getOrderNo)
                .orderByAsc(TestCase::getId));
    }

    public List<TestCase> allCases(long problemId) {
        return testCaseMapper.selectList(new LambdaQueryWrapper<TestCase>()
                .eq(TestCase::getProblemId, problemId)
                .orderByAsc(TestCase::getOrderNo)
                .orderByAsc(TestCase::getId));
    }

    @Transactional
    public Problem create(ProblemForm form) {
        validateProblemForm(form);
        if (form.getFirstExpectedOutput() == null || form.getFirstExpectedOutput().isEmpty()) {
            throw new IllegalArgumentException("至少需要 1 个测试点");
        }
        validateTestCaseData(form.getFirstInput(), form.getFirstExpectedOutput());
        LocalDateTime now = LocalDateTime.now();
        Problem problem = new Problem();
        problem.setTitle(form.getTitle());
        problem.setDescription(form.getDescription());
        problem.setDifficulty(form.getDifficulty());
        problem.setTimeLimitMs(form.getTimeLimitMs());
        problem.setMemoryLimitMb(form.getMemoryLimitMb());
        problem.setIsPublic(Boolean.TRUE.equals(form.getIsPublic()));
        problem.setIsDeleted(false);
        problem.setCreatedAt(now);
        problem.setUpdatedAt(now);
        problemMapper.insert(problem);

        TestCase first = new TestCase();
        first.setProblemId(problem.getId());
        first.setInput(form.getFirstInput() == null ? "" : form.getFirstInput());
        first.setExpectedOutput(form.getFirstExpectedOutput());
        first.setIsSample(Boolean.TRUE.equals(form.getFirstIsSample()));
        first.setOrderNo(1);
        testCaseMapper.insert(first);

        return problem;
    }

    @Transactional
    public void update(long id, ProblemForm form) {
        Problem problem = problemMapper.selectById(id);
        if (problem == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        validateProblemForm(form);
        problem.setTitle(form.getTitle());
        problem.setDescription(form.getDescription());
        problem.setDifficulty(form.getDifficulty());
        problem.setTimeLimitMs(form.getTimeLimitMs());
        problem.setMemoryLimitMb(form.getMemoryLimitMb());
        problem.setIsPublic(Boolean.TRUE.equals(form.getIsPublic()));
        problem.setUpdatedAt(LocalDateTime.now());
        problemMapper.updateById(problem);
    }

    @Transactional
    public void softDelete(long id) {
        Problem problem = problemMapper.selectById(id);
        if (problem == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        problem.setIsDeleted(true);
        problem.setUpdatedAt(LocalDateTime.now());
        problemMapper.updateById(problem);
    }

    @Transactional
    public void restore(long id) {
        Problem problem = lockProblem(id);
        Long caseCount = testCaseMapper.selectCount(new LambdaQueryWrapper<TestCase>()
                .eq(TestCase::getProblemId, id));
        if (caseCount == null || caseCount == 0) {
            throw new IllegalArgumentException("题目至少需要 1 个测试点才能恢复");
        }
        problem.setIsDeleted(false);
        problem.setUpdatedAt(LocalDateTime.now());
        problemMapper.updateById(problem);
    }

    @Transactional
    public TestCase addCase(long problemId, TestCaseForm form) {
        lockProblem(problemId);
        validateCaseForm(form);
        requireUniqueOrderNo(problemId, form.getOrderNo(), null);
        TestCase testCase = new TestCase();
        testCase.setProblemId(problemId);
        testCase.setInput(form.getInput() == null ? "" : form.getInput());
        testCase.setExpectedOutput(form.getExpectedOutput());
        testCase.setIsSample(Boolean.TRUE.equals(form.getIsSample()));
        testCase.setOrderNo(form.getOrderNo());
        testCaseMapper.insert(testCase);
        return testCase;
    }

    @Transactional
    public TestCase updateCase(long problemId, long caseId, TestCaseForm form) {
        lockProblem(problemId);
        TestCase testCase = requireCaseOfProblem(problemId, caseId);
        validateCaseForm(form);
        requireUniqueOrderNo(problemId, form.getOrderNo(), caseId);
        testCase.setInput(form.getInput() == null ? "" : form.getInput());
        testCase.setExpectedOutput(form.getExpectedOutput());
        testCase.setIsSample(Boolean.TRUE.equals(form.getIsSample()));
        testCase.setOrderNo(form.getOrderNo());
        testCaseMapper.updateById(testCase);
        return testCase;
    }

    @Transactional
    public void deleteCase(long problemId, long caseId) {
        lockProblem(problemId);
        TestCase testCase = requireCaseOfProblem(problemId, caseId);
        Long count = testCaseMapper.selectCount(new LambdaQueryWrapper<TestCase>()
                .eq(TestCase::getProblemId, problemId));
        if (count == null || count <= 1) {
            throw new IllegalArgumentException("至少需要保留 1 个测试点");
        }
        testCaseMapper.deleteById(testCase.getId());
    }

    private void validateProblemForm(ProblemForm form) {
        if (form.getTitle() == null || form.getTitle().isBlank()) {
            throw new IllegalArgumentException("标题不能为空");
        }
        if (form.getTitle().length() > 200) {
            throw new IllegalArgumentException("标题不能超过 200 字");
        }
        if (form.getDescription() == null || form.getDescription().isBlank()) {
            throw new IllegalArgumentException("题面不能为空");
        }
        if (form.getDifficulty() == null) {
            throw new IllegalArgumentException("难度不能为空");
        }
        if (form.getTimeLimitMs() == null || form.getTimeLimitMs() < 500 || form.getTimeLimitMs() > 10000) {
            throw new IllegalArgumentException("时间限制需在 500–10000 ms");
        }
        if (form.getMemoryLimitMb() == null || form.getMemoryLimitMb() < 128 || form.getMemoryLimitMb() > 1024) {
            throw new IllegalArgumentException("内存限制需在 128–1024 MB");
        }
    }

    private void validateCaseForm(TestCaseForm form) {
        if (form.getExpectedOutput() == null || form.getExpectedOutput().isEmpty()) {
            throw new IllegalArgumentException("期望输出不能为空");
        }
        validateTestCaseData(form.getInput(), form.getExpectedOutput());
        if (form.getOrderNo() == null || form.getOrderNo() < 1 || form.getOrderNo() > 1000) {
            throw new IllegalArgumentException("顺序号需在 1–1000");
        }
    }

    private void validateTestCaseData(String input, String expectedOutput) {
        if (input != null && input.length() > MAX_TESTCASE_DATA_CHARS) {
            throw new IllegalArgumentException("测试点输入不能超过 1000000 字符");
        }
        if (expectedOutput != null && expectedOutput.length() > MAX_TESTCASE_DATA_CHARS) {
            throw new IllegalArgumentException("测试点期望输出不能超过 1000000 字符");
        }
    }

    private Problem lockProblem(long problemId) {
        Problem problem = problemMapper.selectByIdForUpdate(problemId);
        if (problem == null) {
            throw new IllegalArgumentException("题目不存在");
        }
        return problem;
    }

    private void requireUniqueOrderNo(long problemId, Integer orderNo, Long excludingCaseId) {
        LambdaQueryWrapper<TestCase> query = new LambdaQueryWrapper<TestCase>()
                .eq(TestCase::getProblemId, problemId)
                .eq(TestCase::getOrderNo, orderNo);
        if (excludingCaseId != null) {
            query.ne(TestCase::getId, excludingCaseId);
        }
        Long count = testCaseMapper.selectCount(query);
        if (count != null && count > 0) {
            throw new IllegalArgumentException("顺序号已存在");
        }
    }

    private TestCase requireCaseOfProblem(long problemId, long caseId) {
        TestCase testCase = testCaseMapper.selectById(caseId);
        if (testCase == null || testCase.getProblemId() == null || testCase.getProblemId() != problemId) {
            throw new IllegalArgumentException("测试点不存在");
        }
        return testCase;
    }
}
