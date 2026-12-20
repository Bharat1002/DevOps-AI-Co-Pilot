package com.copilot.auth;

import com.copilot.common.error.ApiException;
import com.copilot.workspace.WorkspaceService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class AuthRegistrationLockTest {

    @Test
    void blocksPublicRegistrationWhenDisabled() {
        UserRepository userRepository = mock(UserRepository.class);
        AuthProperties lockedProps = new AuthProperties(
                "ZGV2LWp3dC1zaWduaW5nLWtleS0zMmJ5dGVzLTAwMDE=",
                900,
                604800,
                true,
                List.of("https://copilot.bharatjc1002.dev"),
                false
        );

        AuthService authService = new AuthService(
                userRepository,
                mock(RefreshTokenRepository.class),
                new BCryptPasswordEncoder(4),
                mock(JwtService.class),
                mock(AuthCookieService.class),
                lockedProps,
                mock(WorkspaceService.class)
        );

        assertThat(authService.isPublicRegistrationAllowed()).isFalse();
        assertThatThrownBy(() -> authService.register(
                "intruder@example.com",
                "Intruder",
                "SomePass123!",
                new MockHttpServletResponse()
        ))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        verifyNoInteractions(userRepository);
    }
}
