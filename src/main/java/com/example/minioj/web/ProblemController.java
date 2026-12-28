package com.example.minioj.web;

import com.example.minioj.problem.Problem;
import com.example.minioj.problem.ProblemService;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@Controller
public class ProblemController {

    private final ProblemService problemService;

    public ProblemController(ProblemService problemService) {
        this.problemService = problemService;
    }

    @GetMapping("/")
    public String list(Model model, Authentication authentication) {
        model.addAttribute("problems", problemService.listPublic());
        model.addAttribute("isAdmin", isAdmin(authentication));
        model.addAttribute("currentUsername", authentication != null ? authentication.getName() : null);
        return "problems/list";
    }

    @GetMapping("/problems/{id}")
    public String detail(@PathVariable long id, Model model, Authentication authentication) {
        boolean admin = isAdmin(authentication);
        Problem problem = problemService.getForView(id, admin);
        model.addAttribute("problem", problem);
        model.addAttribute("samples", problemService.sampleCases(id));
        model.addAttribute("isAdmin", admin);
        model.addAttribute("currentUsername", authentication != null ? authentication.getName() : null);
        return "problems/detail";
    }

    private boolean isAdmin(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }
}
