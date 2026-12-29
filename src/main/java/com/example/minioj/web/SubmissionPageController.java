package com.example.minioj.web;

import com.example.minioj.auth.AppUserPrincipal;
import com.example.minioj.problem.Problem;
import com.example.minioj.problem.ProblemMapper;
import com.example.minioj.submission.Submission;
import com.example.minioj.submission.SubmissionService;
import com.example.minioj.web.api.dto.SubmissionDetailResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Controller
public class SubmissionPageController {

    private final SubmissionService submissionService;
    private final ProblemMapper problemMapper;

    public SubmissionPageController(SubmissionService submissionService, ProblemMapper problemMapper) {
        this.submissionService = submissionService;
        this.problemMapper = problemMapper;
    }

    @GetMapping("/submissions")
    public String list(@AuthenticationPrincipal AppUserPrincipal principal, Model model) {
        List<Submission> submissions = submissionService.listMine(principal.getId());
        Map<Long, String> problemTitles = new HashMap<>();
        if (!submissions.isEmpty()) {
            Set<Long> problemIds = submissions.stream().map(Submission::getProblemId).collect(Collectors.toSet());
            for (Problem problem : problemMapper.selectBatchIds(problemIds)) {
                problemTitles.put(problem.getId(), problem.getTitle());
            }
        }
        model.addAttribute("submissions", submissions);
        model.addAttribute("problems", problemTitles);
        model.addAttribute("isAdmin", isAdmin(principal));
        model.addAttribute("currentUsername", principal.getUsername());
        return "submissions/list";
    }

    @GetMapping("/submissions/{id}")
    public String detail(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal principal, Model model) {
        boolean admin = isAdmin(principal);
        Submission submission = submissionService.requireVisible(id, principal.getId(), admin);
        SubmissionDetailResponse detail = submissionService.detail(id, principal.getId(), admin);
        Problem problem = problemMapper.selectById(submission.getProblemId());
        boolean problemVisible = problem != null
                && !Boolean.TRUE.equals(problem.getIsDeleted())
                && (admin || Boolean.TRUE.equals(problem.getIsPublic()));
        model.addAttribute("submission", submission);
        model.addAttribute("detail", detail);
        model.addAttribute("problemVisible", problemVisible);
        model.addAttribute("isAdmin", admin);
        model.addAttribute("currentUsername", principal.getUsername());
        return "submissions/detail";
    }

    private boolean isAdmin(AppUserPrincipal principal) {
        return principal.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }
}
