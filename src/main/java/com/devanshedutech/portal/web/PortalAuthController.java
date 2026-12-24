package com.devanshedutech.portal.web;

import com.devanshedutech.controller.RateLimiter;
import com.devanshedutech.model.Role;
import com.devanshedutech.model.User;
import com.devanshedutech.portal.service.StudentAccounts;
import com.devanshedutech.portal.service.StudentViews;
import com.devanshedutech.repository.UserRepository;
import com.devanshedutech.security.PasswordPolicy;
import com.devanshedutech.service.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Map;

/**
 * Student sign-in. The same authentication manager, session and audit trail as the staff login;
 * the only difference is that a student may type their mobile number instead of an email.
 */
@RestController
public class PortalAuthController {

    private static final String REFUSED = "That mobile number or password is not right.";

    private final AuthenticationManager authenticationManager;
    private final UserRepository users;
    private final StudentAccounts accounts;
    private final StudentViews views;
    private final AuditService audit;
    private final RateLimiter rateLimiter;
    private final PortalFlagFilter flag;
    @org.springframework.beans.factory.annotation.Value("${app.portal.logins-per-address-per-minute:150}")
    private int loginsPerAddress = 150;

    public PortalAuthController(AuthenticationManager authenticationManager, UserRepository users,
                                StudentAccounts accounts, StudentViews views, AuditService audit,
                                RateLimiter rateLimiter, PortalFlagFilter flag) {
        this.authenticationManager = authenticationManager;
        this.users = users;
        this.accounts = accounts;
        this.views = views;
        this.audit = audit;
        this.rateLimiter = rateLimiter;
        this.flag = flag;
    }

    public record LoginRequest(String identifier, String password) {}

    /** Lets the website decide whether to show the portal at all. */
    @GetMapping("/api/public/portal/status")
    public Map<String, Object> status() {
        return Map.of("enabled", flag.isEnabled());
    }

    @PostMapping("/api/auth/student/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest body, HttpServletRequest request) {
        String typed = body.identifier() == null ? "" : body.identifier().trim();
        if (typed.isEmpty() || typed.length() > 254 || !PasswordPolicy.acceptableLogin(body.password())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(REFUSED);
        }
        // A whole class signs in from one lab, behind one network address, in the same minute. The
        // per-address limit has to fit that; guessing at one account is held back by the tighter limit below.
        if (rateLimiter.exceeded("student-login-ip", rateLimiter.clientKey(request), loginsPerAddress)
                || rateLimiter.exceeded("student-login-account", typed.toLowerCase(Locale.ROOT), 10)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "60")
                    .body("Too many sign-in attempts. Wait a minute and try again.");
        }
        // One answer for an unknown number, a wrong password and a staff account, so this
        // endpoint cannot be used to find out who has a login.
        String email = accounts.resolveLogin(typed).orElse(null);
        User user = email == null ? null : users.findByEmailIgnoreCase(email).orElse(null);
        if (user == null || user.role() != Role.STUDENT) {
            audit.recordAnonymous(typed, AuditService.LOGIN_FAILED, "Failed student sign-in", request);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(REFUSED);
        }
        try {
            Authentication authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(user.getEmail(), body.password()));
            user.setLastLoginAt(LocalDateTime.now());
            users.save(user);
            audit.record(user, AuditService.LOGIN, "Student signed in", request);
            if (request.getSession(false) != null) request.changeSessionId();
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(authentication);
            SecurityContextHolder.setContext(context);
            HttpSession session = request.getSession(true);
            session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
            return ResponseEntity.ok(views.me(user));
        } catch (AuthenticationException e) {
            SecurityContextHolder.clearContext();
            audit.recordAnonymous(typed, AuditService.LOGIN_FAILED, "Failed student sign-in", request);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(REFUSED);
        }
    }
}
