package com.example.minioj.web.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record CreateSubmissionRequest(
        @NotNull Long problemId,
        @NotBlank String language,
        @NotBlank String sourceCode) {
}
