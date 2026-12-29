package com.example.minioj.config;

import com.example.minioj.problem.ProblemMapper;
import com.example.minioj.problem.Problem;
import com.example.minioj.problem.ProblemService;
import com.example.minioj.user.Role;
import com.example.minioj.user.User;
import com.example.minioj.user.UserMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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

        newInitializer("new-secret").run();

        assertThat(admin.getPasswordHash()).isEqualTo("new-hash");
        verify(userMapper).updateById(admin);
    }

    @Test
    void defaultPasswordDoesNotOverwriteExistingAdmin() {
        User admin = admin("custom-hash");
        when(userMapper.findByUsername("admin")).thenReturn(admin);
        when(problemMapper.selectCount(any())).thenReturn(2L);

        newInitializer("admin123").run();

        assertThat(admin.getPasswordHash()).isEqualTo("custom-hash");
        verify(passwordEncoder, never()).encode(anyString());
        verify(userMapper, never()).updateById(any(User.class));
    }

    @Test
    void createsAdminWhenMissing() {
        when(userMapper.findByUsername("admin")).thenReturn(null);
        when(passwordEncoder.encode("new-secret")).thenReturn("hash");
        when(problemMapper.selectCount(any())).thenReturn(2L);

        newInitializer("new-secret").run();

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        User created = captor.getValue();
        assertThat(created.getUsername()).isEqualTo("admin");
        assertThat(created.getPasswordHash()).isEqualTo("hash");
        assertThat(created.getRole()).isEqualTo(Role.ADMIN);
    }

    @Test
    void concurrentAdminInsertRaceDoesNotCrashStartup() {
        when(userMapper.findByUsername("admin")).thenReturn(null);
        when(passwordEncoder.encode("admin123")).thenReturn("hash");
        doThrow(new DuplicateKeyException("duplicate admin")).when(userMapper).insert(any(User.class));
        when(problemMapper.selectCount(any())).thenReturn(0L);
        when(problemService.create(any())).thenAnswer(inv -> {
            Problem p = new Problem();
            p.setId(7L);
            return p;
        });

        newInitializer("admin123").run();

        verify(problemService, times(2)).create(any());
        verify(problemService, times(2)).addCase(eq(7L), any());
    }

    @Test
    void blankAdminPasswordFailsWithClearMessage() {
        DataInitializer init = newInitializer("   ");

        assertThatThrownBy(init::run)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("不能为空");
        verify(userMapper, never()).findByUsername(anyString());
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    void over72ByteAdminPasswordFailsWithClearMessage() {
        DataInitializer init = newInitializer("密".repeat(25));

        assertThatThrownBy(init::run)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("72");
        verify(userMapper, never()).insert(any(User.class));
    }
    private DataInitializer newInitializer(String password) {
        return new DataInitializer(userMapper, passwordEncoder, password,
                new ExampleProblemSeeder(userMapper, problemMapper, problemService));
    }
}