package com.example.minioj.web;

import com.example.minioj.user.User;
import com.example.minioj.user.UserMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.ui.ExtendedModelMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthControllerTest {

    @Mock
    private UserMapper userMapper;
    @Mock
    private PasswordEncoder passwordEncoder;
    @InjectMocks
    private AuthController controller;

    @Test
    void duplicateUsernameRaceIsReportedAsValidationError() {
        when(userMapper.findByUsername("alice")).thenReturn(null);
        when(passwordEncoder.encode("secret1")).thenReturn("hash");
        doThrow(new DuplicateKeyException("duplicate username"))
                .when(userMapper).insert(any(User.class));
        ExtendedModelMap model = new ExtendedModelMap();

        String view = controller.register("alice", "secret1", "secret1", model);

        assertThat(view).isEqualTo("register");
        assertThat(model.get("error")).isEqualTo("用户名已存在");
    }

    @Test
    void multiBytePasswordExceeding72BytesIsRejectedWithout500() {
        String password = "密".repeat(25);
        ExtendedModelMap model = new ExtendedModelMap();

        String view = controller.register("alice", password, password, model);

        assertThat(view).isEqualTo("register");
        assertThat(String.valueOf(model.get("error"))).contains("72");
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    void multiBytePasswordWithin72BytesIsAccepted() {
        String password = "密".repeat(20);
        when(passwordEncoder.encode(password)).thenReturn("hash");
        ExtendedModelMap model = new ExtendedModelMap();

        String view = controller.register("alice", password, password, model);

        assertThat(view).isEqualTo("redirect:/login?registered");
        verify(userMapper).insert(any(User.class));
    }
}
