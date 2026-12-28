package com.example.minioj.web.api;

import com.example.minioj.auth.AppUserPrincipal;
import com.example.minioj.submission.Submission;
import com.example.minioj.submission.SubmissionService;
import com.example.minioj.web.api.dto.CreateSubmissionRequest;
import com.example.minioj.web.api.dto.SubmissionDetailResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/submissions")
public class SubmissionApiController {

    private final SubmissionService submissionService;

    public SubmissionApiController(SubmissionService submissionService) {
        this.submissionService = submissionService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Long> create(@AuthenticationPrincipal AppUserPrincipal principal,
                                    @Valid @RequestBody CreateSubmissionRequest request) {
        Submission submission = submissionService.createSubmission(principal.getId(), request);
        return Map.of("id", submission.getId());
    }

    @GetMapping("/{id}")
    public SubmissionDetailResponse detail(@PathVariable long id,
                                           @AuthenticationPrincipal AppUserPrincipal principal) {
        return submissionService.detail(id, principal.getId(), isAdmin(principal));
    }

    private boolean isAdmin(AppUserPrincipal principal) {
        return principal.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }
}
