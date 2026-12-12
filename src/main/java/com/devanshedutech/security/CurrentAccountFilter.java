package com.devanshedutech.security;

import com.devanshedutech.model.User;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;

/** Session authorities are a snapshot: refresh them before any endpoint authorises a request. */
public final class CurrentAccountFilter extends OncePerRequestFilter {
    private final AccessService access;
    private final AdminRegistry registry;

    public CurrentAccountFilter(AccessService access, AdminRegistry registry) {
        this.access = access;
        this.registry = registry;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        if (previous != null && previous.isAuthenticated() && !(previous instanceof AnonymousAuthenticationToken)) {
            User user = access.userOf(previous).orElse(null);
            if (user == null || !user.isActive()) {
                if (request.getSession(false) != null) request.getSession(false).invalidate();
                SecurityContextHolder.clearContext();
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
            var authorities = RolePermissions.authorities(registry.resolve(user.getEmail(), user.getRole()))
                    .stream().map(SimpleGrantedAuthority::new).toList();
            if (new java.util.HashSet<>(previous.getAuthorities()).equals(new java.util.HashSet<>(authorities))) {
                chain.doFilter(request, response);
                return;
            }
            Authentication current;
            if (previous instanceof OAuth2AuthenticationToken oauth) {
                current = new OAuth2AuthenticationToken((OAuth2User) previous.getPrincipal(), authorities,
                        oauth.getAuthorizedClientRegistrationId());
            } else {
                current = new UsernamePasswordAuthenticationToken(previous.getPrincipal(), null, authorities);
            }
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(current);
            SecurityContextHolder.setContext(context);
            // Spring Security 6 uses explicit saves. Retain the refreshed snapshot for the next request.
            if (request.getSession(false) != null) request.getSession(false).setAttribute(
                    HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        }
        chain.doFilter(request, response);
    }
}
