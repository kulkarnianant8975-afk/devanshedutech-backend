package com.devanshedutech.security;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PasswordPolicyTest {
    @Test void capsNewPasswordsByUtf8BytesRatherThanJavaCharacters() {
        assertTrue(PasswordPolicy.validNewPassword("a".repeat(72)));
        assertFalse(PasswordPolicy.validNewPassword("a".repeat(73)));
        assertTrue(PasswordPolicy.validNewPassword("अ".repeat(24)));
        assertFalse(PasswordPolicy.validNewPassword("अ".repeat(25)));
        assertFalse(PasswordPolicy.validNewPassword("short"));
    }
    @Test void loginRemainsCompatibleWithPreviouslyAcceptedLongPasswords() {
        assertTrue(PasswordPolicy.acceptableLogin("a".repeat(100)));
        assertFalse(PasswordPolicy.acceptableLogin("a".repeat(1025)));
        assertFalse(PasswordPolicy.acceptableLogin(null));
    }
}
