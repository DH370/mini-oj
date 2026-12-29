package com.example.minioj.web.admin;

import com.example.minioj.problem.Problem;
import com.example.minioj.problem.ProblemForm;
import com.example.minioj.problem.ProblemService;
import com.example.minioj.problem.TestCase;
import com.example.minioj.problem.TestCaseForm;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

@Controller
@RequestMapping("/admin/problems")
public class AdminProblemController {

    private final ProblemService problemService;

    public AdminProblemController(ProblemService problemService) {
        this.problemService = problemService;
    }

    @ModelAttribute("isAdmin")
    public boolean isAdmin() {
        return true;
    }

    @ModelAttribute("currentUsername")
    public String currentUsername(Authentication authentication) {
        return authentication != null ? authentication.getName() : null;
    }

    @GetMapping
    public String list(Model model) {
        model.addAttribute("problems", problemService.listAllForAdmin());
        return "admin/problems";
    }

    @GetMapping("/new")
    public String newForm(Model model) {
        model.addAttribute("problemForm", new ProblemForm());
        model.addAttribute("editing", false);
        return "admin/problem-form";
    }

    @PostMapping
    public String create(@ModelAttribute("problemForm") ProblemForm form, Model model) {
        try {
            Problem problem = problemService.create(form);
            return "redirect:/admin/problems/" + problem.getId();
        } catch (IllegalArgumentException e) {
            model.addAttribute("error", e.getMessage());
            model.addAttribute("editing", false);
            return "admin/problem-form";
        }
    }

    @GetMapping("/{id}")
    public String edit(@PathVariable long id, Model model) {
        Problem problem = problemService.getForView(id, true);
        ProblemForm form = new ProblemForm();
        form.setTitle(problem.getTitle());
        form.setDescription(problem.getDescription());
        form.setDifficulty(problem.getDifficulty());
        form.setTimeLimitMs(problem.getTimeLimitMs());
        form.setMemoryLimitMb(problem.getMemoryLimitMb());
        form.setIsPublic(problem.getIsPublic());
        model.addAttribute("problem", problem);
        model.addAttribute("problemForm", form);
        List<TestCase> cases = problemService.allCases(id);
        model.addAttribute("cases", cases);
        model.addAttribute("nextOrderNo", cases.stream().mapToInt(TestCase::getOrderNo).max().orElse(0) + 1);
        model.addAttribute("editing", true);
        return "admin/problem-cases";
    }

    @PostMapping("/{id}")
    public String update(@PathVariable long id, @ModelAttribute("problemForm") ProblemForm form,
                         Model model, RedirectAttributes redirectAttributes) {
        try {
            problemService.update(id, form);
        } catch (IllegalArgumentException e) {
            model.addAttribute("error", e.getMessage());
            model.addAttribute("problem", problemService.getForView(id, true));
            List<TestCase> cases = problemService.allCases(id);
            model.addAttribute("cases", cases);
            model.addAttribute("nextOrderNo", cases.stream().mapToInt(TestCase::getOrderNo).max().orElse(0) + 1);
            model.addAttribute("editing", true);
            return "admin/problem-cases";
        }
        redirectAttributes.addFlashAttribute("message", "题目已保存");
        return "redirect:/admin/problems/" + id;
    }

    @PostMapping("/{id}/delete")
    public String delete(@PathVariable long id) {
        problemService.softDelete(id);
        return "redirect:/admin/problems";
    }

    @PostMapping("/{id}/restore")
    public String restore(@PathVariable long id, RedirectAttributes redirectAttributes) {
        try {
            problemService.restore(id);
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/problems";
    }

    @PostMapping("/{id}/cases")
    public String addCase(@PathVariable long id, @ModelAttribute TestCaseForm form, RedirectAttributes redirectAttributes) {
        try {
            problemService.addCase(id, form);
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/problems/" + id;
    }

    @PostMapping("/{id}/cases/{caseId}")
    public String updateCase(@PathVariable long id, @PathVariable long caseId,
                             @ModelAttribute TestCaseForm form, RedirectAttributes redirectAttributes) {
        try {
            problemService.updateCase(id, caseId, form);
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/problems/" + id;
    }

    @PostMapping("/{id}/cases/{caseId}/delete")
    public String deleteCase(@PathVariable long id, @PathVariable long caseId, RedirectAttributes redirectAttributes) {
        try {
            problemService.deleteCase(id, caseId);
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/problems/" + id;
    }
}
