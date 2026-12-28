package com.example.minioj.web;

import com.example.minioj.problem.Problem;
import com.example.minioj.problem.ProblemService;
import com.example.minioj.submission.SubmissionService;
import com.example.minioj.judge.Language;
import com.example.minioj.auth.AppUserPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.List;

@Controller
public class ProblemController {

    private final ProblemService problemService;
    private final SubmissionService submissionService;

    public ProblemController(ProblemService problemService, SubmissionService submissionService) {
        this.problemService = problemService;
        this.submissionService = submissionService;
    }

    @GetMapping("/")
    public String list(Model model, Authentication authentication) {
        model.addAttribute("problems", problemService.listPublic());
        model.addAttribute("isAdmin", isAdmin(authentication));
        model.addAttribute("currentUsername", authentication != null ? authentication.getName() : null);
        return "problems/list";
    }

    @GetMapping("/problems/{id}")
    public String detail(@PathVariable long id, Model model, Authentication authentication,
                         @AuthenticationPrincipal AppUserPrincipal principal) {
        boolean admin = isAdmin(authentication);
        Problem problem = problemService.getForView(id, admin);
        model.addAttribute("problem", problem);
        model.addAttribute("samples", problemService.sampleCases(id));
        model.addAttribute("isAdmin", admin);
        model.addAttribute("currentUsername", authentication != null ? authentication.getName() : null);
        model.addAttribute("languages", Language.values());
        model.addAttribute("mySubmissions",
                principal != null ? submissionService.listForSubmissionForm(principal.getId(), id) : List.of());
        return "problems/detail";
    }

    private boolean isAdmin(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }
}
