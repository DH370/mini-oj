package com.example.minioj.submission;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.minioj.judge.Language;
import com.example.minioj.problem.Problem;
import com.example.minioj.problem.ProblemMapper;
import com.example.minioj.web.api.dto.CaseDetailResponse;
import com.example.minioj.web.api.dto.CreateSubmissionRequest;
import com.example.minioj.web.api.dto.SubmissionDetailResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class SubmissionService {

    private static final int MAX_SOURCE_LENGTH = 65536;

    private final SubmissionMapper submissionMapper;
    private final SubmissionCaseMapper submissionCaseMapper;
    private final ProblemMapper problemMapper;
    private final SubmissionQuotaGuard quotaGuard;

    public SubmissionService(SubmissionMapper submissionMapper,
                             SubmissionCaseMapper submissionCaseMapper,
                             ProblemMapper problemMapper,
                             SubmissionQuotaGuard quotaGuard) {
        this.submissionMapper = submissionMapper;
        this.submissionCaseMapper = submissionCaseMapper;
        this.problemMapper = problemMapper;
        this.quotaGuard = quotaGuard;
    }

    public Submission createSubmission(long userId, CreateSubmissionRequest req) {
        if (req == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请求体不能为空");
        }
        String sourceCode = req.sourceCode();
        if (sourceCode == null || sourceCode.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "代码不能为空");
        }
        if (sourceCode.length() > MAX_SOURCE_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "代码长度不能超过 65536 字符");
        }
        Language language = parseLanguage(req.language());
        if (req.problemId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "题目不能为空");
        }
        Problem problem = problemMapper.selectById(req.problemId());
        if (problem == null
                || !Boolean.TRUE.equals(problem.getIsPublic())
                || Boolean.TRUE.equals(problem.getIsDeleted())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "题目不存在");
        }

        quotaGuard.check(userId, () -> submissionMapper.countActiveByUser(userId));

        Submission submission = new Submission();
        submission.setProblemId(req.problemId());
        submission.setUserId(userId);
        submission.setLanguage(language);
        submission.setSourceCode(sourceCode);
        submission.setStatus(SubmissionStatus.PENDING);
        submission.setResult(null);
        submission.setPassedCases(0);
        submission.setTotalCases(0);
        submission.setTimeUsedMs(0);
        submission.setMemoryUsedKb(0);
        submission.setCreatedAt(LocalDateTime.now());
        submissionMapper.insert(submission);
        return submission;
    }

    public List<Submission> listForSubmissionForm(long userId, long problemId) {
        return submissionMapper.selectList(summaryWrapper()
                .eq(Submission::getProblemId, problemId)
                .eq(Submission::getUserId, userId)
                .orderByDesc(Submission::getId)
                .last("LIMIT 200"));
    }

    public List<Submission> listMine(long userId) {
        return submissionMapper.selectList(summaryWrapper()
                .eq(Submission::getUserId, userId)
                .orderByDesc(Submission::getId)
                .last("LIMIT 200"));
    }

    private LambdaQueryWrapper<Submission> summaryWrapper() {
        return new LambdaQueryWrapper<Submission>()
                .select(Submission::getId, Submission::getProblemId, Submission::getLanguage,
                        Submission::getStatus, Submission::getResult, Submission::getCreatedAt);
    }

    public Submission requireVisible(long submissionId, long requesterId, boolean requesterIsAdmin) {
        Submission submission = submissionMapper.selectById(submissionId);
        if (submission == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "提交不存在");
        }
        if (!requesterIsAdmin && !submission.getUserId().equals(requesterId)) {
            throw new AccessDeniedException("无权查看该提交");
        }
        return submission;
    }

    public SubmissionDetailResponse detail(long submissionId, long requesterId, boolean requesterIsAdmin) {
        Submission submission = requireVisible(submissionId, requesterId, requesterIsAdmin);
        Problem problem = problemMapper.selectById(submission.getProblemId());
        String problemTitle = problem != null ? problem.getTitle() : null;
        List<SubmissionCase> cases = submissionCaseMapper.selectList(new LambdaQueryWrapper<SubmissionCase>()
                .eq(SubmissionCase::getSubmissionId, submissionId)
                .orderByAsc(SubmissionCase::getCaseNo));
        List<CaseDetailResponse> caseResponses = cases.stream()
                .map(c -> new CaseDetailResponse(
                        intVal(c.getCaseNo()),
                        c.getStatus(),
                        intVal(c.getTimeMs()),
                        intVal(c.getMemoryKb()),
                        c.getOutputPreview()))
                .toList();
        return new SubmissionDetailResponse(
                submission.getId(),
                submission.getProblemId(),
                problemTitle,
                submission.getLanguage() != null ? submission.getLanguage().name() : null,
                submission.getStatus() != null ? submission.getStatus().name() : null,
                submission.getResult() != null ? submission.getResult().name() : null,
                intVal(submission.getPassedCases()),
                intVal(submission.getTotalCases()),
                intVal(submission.getTimeUsedMs()),
                intVal(submission.getMemoryUsedKb()),
                submission.getCompileOutput(),
                caseResponses);
    }

    private Language parseLanguage(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支持的语言");
        }
        try {
            return Language.valueOf(raw);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支持的语言");
        }
    }

    private static int intVal(Integer value) {
        return value == null ? 0 : value;
    }
}
