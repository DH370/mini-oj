package com.example.minioj.web;

import com.example.minioj.user.Role;
import com.example.minioj.user.User;
import com.example.minioj.user.UserMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.LocalDateTime;
import java.util.regex.Pattern;

@Controller
public class AuthController {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9_]{3,20}$");

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;

    public AuthController(UserMapper userMapper, PasswordEncoder passwordEncoder) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
    }

    @GetMapping("/login")
    public String loginPage() {
        return "login";
    }

    @GetMapping("/register")
    public String registerPage() {
        return "register";
    }

    @PostMapping("/register")
    public String register(@RequestParam(required = false) String username,
                           @RequestParam(required = false) String password,
                           @RequestParam(required = false) String confirmPassword,
                           Model model) {
        String error = null;
        if (username == null || !USERNAME_PATTERN.matcher(username).matches()) {
            error = "用户名需为 3–20 位字母、数字或下划线";
        } else if (password == null || password.length() < 6 || password.length() > 50
                || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            error = "密码长度需为 6–50 位，且 UTF-8 编码不超过 72 字节（中文建议不超过 24 字）";
        } else if (confirmPassword == null || !confirmPassword.equals(password)) {
            error = "两次输入的密码不一致";
        } else if (userMapper.findByUsername(username) != null) {
            error = "用户名已存在";
        }

        if (error != null) {
            model.addAttribute("error", error);
            model.addAttribute("username", username);
            return "register";
        }

        User user = new User();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setRole(Role.USER);
        user.setCreatedAt(LocalDateTime.now());
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            model.addAttribute("error", "用户名已存在");
            model.addAttribute("username", username);
            return "register";
        }

        return "redirect:/login?registered";
    }
}
