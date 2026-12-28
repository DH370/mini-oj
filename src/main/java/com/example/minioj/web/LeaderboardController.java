package com.example.minioj.web;

import com.example.minioj.auth.AppUserPrincipal;
import com.example.minioj.leaderboard.LeaderboardService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class LeaderboardController {

    private final LeaderboardService leaderboardService;

    public LeaderboardController(LeaderboardService leaderboardService) {
        this.leaderboardService = leaderboardService;
    }

    @GetMapping("/leaderboard")
    public String leaderboard(@AuthenticationPrincipal AppUserPrincipal principal, Model model) {
        model.addAttribute("rows", leaderboardService.rows());
        model.addAttribute("isAdmin", isAdmin(principal));
        model.addAttribute("currentUsername", principal != null ? principal.getUsername() : null);
        return "leaderboard";
    }

    private boolean isAdmin(AppUserPrincipal principal) {
        return principal != null && principal.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }
}
