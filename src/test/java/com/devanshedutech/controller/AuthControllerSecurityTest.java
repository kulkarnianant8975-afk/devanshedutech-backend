package com.devanshedutech.controller;

import com.devanshedutech.dto.AuthDTOs.*;
import com.devanshedutech.model.User;
import com.devanshedutech.repository.UserRepository;
import com.devanshedutech.security.*;
import com.devanshedutech.service.AuditService;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import org.springframework.security.authentication.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuthControllerSecurityTest {
    private final AuthenticationManager manager = mock(AuthenticationManager.class);
    private final UserRepository users = mock(UserRepository.class);
    private AuthController controller;
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    @BeforeEach void setup() {
        controller = new AuthController(manager, users, mock(PasswordEncoder.class),
                new AdminRegistry("owner@example.com", "", "", "", ""), mock(AccessService.class), mock(AuditService.class));
        ReflectionTestUtils.setField(controller, "rateLimiter", new RateLimiter());
        ReflectionTestUtils.setField(controller, "selfRegistrationEnabled", true);
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void passwordLoginRotatesTheExistingSessionAndSupportsLegacyLongPasswords() {
        request.setSession(new MockHttpSession());
        String oldId = request.getSession().getId();
        User user = User.builder().id("1").email("staff@example.com").active(true).build();
        when(users.findByEmailIgnoreCase("staff@example.com")).thenReturn(Optional.of(user));
        when(manager.authenticate(any())).thenReturn(new UsernamePasswordAuthenticationToken("staff@example.com", null, List.of()));
        assertEquals(200, controller.login(LoginRequest.builder().email("staff@example.com").password("a".repeat(100)).build(), request).getStatusCode().value());
        assertNotEquals(oldId, request.getSession().getId());
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test void repeatedFailedSignInsAreRateLimited() {
        when(manager.authenticate(any())).thenThrow(new BadCredentialsException("bad"));
        LoginRequest credentials = LoginRequest.builder().email("staff@example.com").password("password123").build();
        for (int i = 0; i < 10; i++) assertEquals(401, controller.login(credentials, request).getStatusCode().value());
        assertEquals(429, controller.login(credentials, request).getStatusCode().value());
        verify(manager, times(10)).authenticate(any());
    }

    @Test void publicRegistrationCannotClaimAConfiguredAdministratorEmail() {
        var signup = RegisterRequest.builder().email("owner@example.com").password("password123").build();
        assertEquals(403, controller.register(signup, request).getStatusCode().value());
        verify(users, never()).save(any());
    }

    @Test void publicRegistrationRejectsAnOverlongMultibytePassword() {
        var signup = RegisterRequest.builder().email("staff@example.com").password("अ".repeat(25)).build();
        assertEquals(400, controller.register(signup, request).getStatusCode().value());
        verify(users, never()).save(any());
    }
}
