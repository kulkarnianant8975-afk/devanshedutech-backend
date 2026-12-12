package com.devanshedutech.security;

import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** BCrypt consumes at most 72 bytes, which is fewer than 72 characters for some scripts. */
public final class PasswordPolicy {
    private PasswordPolicy() {}
    public static final String MESSAGE = "Use a password of at least 8 characters and at most 72 UTF-8 bytes.";

    public static boolean validNewPassword(String password) {
        return password != null && password.length() >= 8
                && password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }
    public static void requireNewPassword(String password) {
        if (!validNewPassword(password)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MESSAGE);
    }

    /** Existing BCrypt hashes may have been created from longer input. Keep their login compatible. */
    public static boolean acceptableLogin(String password) {
        return password != null && !password.isEmpty() && password.length() <= 1024;
    }
}
