package com.example.minioj.submission;

import com.example.minioj.judge.Verdict;

import java.util.List;

public record SubmissionCompletion(
        Verdict result,
        int passedCases,
        int totalCases,
        long timeUsedMs,
        long memoryUsedKb,
        String compileOutput,
        List<SubmissionCase> cases) {
}
