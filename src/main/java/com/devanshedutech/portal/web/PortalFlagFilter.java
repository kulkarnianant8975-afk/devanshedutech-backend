package com.devanshedutech.portal.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * The portal's off switch. With {@code PORTAL_ENABLED} unset the whole API answers 404, as if
 * it had never been deployed, so the feature can ship dark and be turned off again in one step.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class PortalFlagFilter extends OncePerRequestFilter {

    private final boolean enabled;

    public PortalFlagFilter(@Value("${app.portal.enabled:false}") boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isEnabled() { return enabled; }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        if (!enabled && (path.startsWith("/api/portal/") || path.startsWith("/api/auth/student/"))) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        chain.doFilter(request, response);
    }
}
