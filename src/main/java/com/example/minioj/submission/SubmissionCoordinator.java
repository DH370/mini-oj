package com.example.minioj.submission;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Service
public class SubmissionCoordinator {

    private final SubmissionMapper submissionMapper;
    private final SubmissionCaseMapper submissionCaseMapper;

    public SubmissionCoordinator(SubmissionMapper submissionMapper, SubmissionCaseMapper submissionCaseMapper) {
        this.submissionMapper = submissionMapper;
        this.submissionCaseMapper = submissionCaseMapper;
    }

    @Transactional
    public Optional<Claim> claimNext() {
        Long id = submissionMapper.lockNextPendingId();
        if (id == null) {
            return Optional.empty();
        }
        String token = UUID.randomUUID().toString();
        if (submissionMapper.markJudging(id, token) != 1) {
            return Optional.empty();
        }
        return Optional.of(new Claim(id, token));
    }

    public boolean heartbeat(long submissionId, String token) {
        return submissionMapper.touchHeartbeat(submissionId, token) == 1;
    }

    @Transactional
    public int recoverStale() {
        return submissionMapper.recoverStale();
    }

    @Transactional
    public boolean complete(long submissionId, String token, SubmissionCompletion completion) {
        int updated = submissionMapper.finish(
                submissionId,
                token,
                completion.result().name(),
                completion.passedCases(),
                completion.totalCases(),
                completion.timeUsedMs(),
                completion.memoryUsedKb(),
                completion.compileOutput());
        if (updated != 1) {
            return false;
        }
        for (SubmissionCase c : completion.cases()) {
            c.setSubmissionId(submissionId);
            submissionCaseMapper.insert(c);
        }
        return true;
    }
}
