package com.example.minioj.config;

import com.example.minioj.problem.ProblemMapper;
import com.example.minioj.problem.ProblemService;
import com.example.minioj.user.Role;
import com.example.minioj.user.User;
import com.example.minioj.user.UserMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DataInitializerTest {

    @Mock
    private UserMapper userMapper;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private ProblemMapper problemMapper;
    @Mock
    private ProblemService problemService;

    private User admin(String hash) {
        User admin = new User();
        admin.setId(1L);
        admin.setUsername("admin");
        admin.setPasswordHash(hash);
        admin.setRole(Role.ADMIN);
        return admin;
    }

    @Test
    void configuredPasswordUpdatesExistingAdmin() {
        User admin = admin("old-hash");
        when(userMapper.findByUsername("admin")).thenReturn(admin);
        when(passwordEncoder.matches("new-secret", "old-hash")).thenReturn(false);
        when(passwordEncoder.encode("new-secret")).thenReturn("new-hash");
        when(problemMapper.selectCount(any())).thenReturn(2L);

        new DataInitializer(userMapper, passwordEncoder, "new-secret", problemMapper, problemService).run();

        assertThat(admin.getPasswordHash()).isEqualTo("new-hash");
        verify(userMapper).updateById(admin);
    }

    @Test
    void defaultPasswordDoesNotOverwriteExistingAdmin() {
        User admin = admin("custom-hash");
        when(userMapper.findByUsername("admin")).thenReturn(admin);
        when(problemMapper.selectCount(any())).thenReturn(2L);

        new DataInitializer(userMapper, passwordEncoder, "admin123", problemMapper, problemService).run();

        assertThat(admin.getPasswordHash()).isEqualTo("custom-hash");
        verify(passwordEncoder, never()).encode(anyString());
        verify(userMapper, never()).updateById(any(User.class));
    }

    @Test
    void createsAdminWhenMissing() {
        when(userMapper.findByUsername("admin")).thenReturn(null);
        when(passwordEncoder.encode("new-secret")).thenReturn("hash");
        when(problemMapper.selectCount(any())).thenReturn(2L);

        new DataInitializer(userMapper, passwordEncoder, "new-secret", problemMapper, problemService).run();

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        User created = captor.getValue();
        assertThat(created.getUsername()).isEqualTo("admin");
        assertThat(created.getPasswordHash()).isEqualTo("hash");
        assertThat(created.getRole()).isEqualTo(Role.ADMIN);
    }
}
