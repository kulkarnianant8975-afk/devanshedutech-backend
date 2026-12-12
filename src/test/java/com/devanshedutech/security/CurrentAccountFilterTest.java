package com.devanshedutech.security;

import com.devanshedutech.model.Role;
import com.devanshedutech.model.User;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CurrentAccountFilterTest {
    private final AccessService access = mock(AccessService.class);
    private final CurrentAccountFilter filter = new CurrentAccountFilter(access, new AdminRegistry("", "", "", "", ""));
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final FilterChain chain = mock(FilterChain.class);

    @BeforeEach void login() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "person@example.com", null, List.of(new SimpleGrantedAuthority("PERM_SETTINGS_MANAGE"))));
        request.setSession(new MockHttpSession());
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void deactivatedAccountCannotReachAControllerWithOldAdminAuthorities() throws Exception {
        User user = User.builder().id("1").email("person@example.com").active(false).build();
        when(access.userOf(any())).thenReturn(Optional.of(user));
        MockHttpSession session = (MockHttpSession) request.getSession();
        filter.doFilter(request, response, chain);
        assertEquals(401, response.getStatus());
        assertTrue(session.isInvalid());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verifyNoInteractions(chain);
    }

    @Test void demotedAccountLosesStaleContentAndSettingsPermissionsBeforeAuthorisation() throws Exception {
        User user = User.builder().id("1").email("person@example.com").active(true).build();
        user.setRole(Role.VIEWER);
        when(access.userOf(any())).thenReturn(Optional.of(user));
        filter.doFilter(request, response, chain);
        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertFalse(auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("PERM_SETTINGS_MANAGE")));
        assertTrue(auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("PERM_LEAD_VIEW_ALL")));
        assertNotNull(request.getSession().getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY));
        verify(chain).doFilter(request, response);
    }

    @Test void missingAccountCannotRetainConfiguredPrivileges() throws Exception {
        when(access.userOf(any())).thenReturn(Optional.empty());
        filter.doFilter(request, response, chain);
        assertEquals(401, response.getStatus());
        verifyNoInteractions(chain);
    }
}
