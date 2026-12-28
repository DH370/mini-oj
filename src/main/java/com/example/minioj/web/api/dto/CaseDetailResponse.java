package com.example.minioj.web.api.dto;

public record CaseDetailResponse(
        int caseNo,
        String status,
        int timeMs,
        int memoryKb,
        String outputPreview) {
}
