package com.example.minioj.web.api.dto;

import java.util.List;

public record SubmissionDetailResponse(
        long id,
        long problemId,
        String problemTitle,
        String language,
        String status,
        String result,
        int passedCases,
        int totalCases,
        int timeUsedMs,
        int memoryUsedKb,
        String compileOutput,
        List<CaseDetailResponse> cases) {
}
