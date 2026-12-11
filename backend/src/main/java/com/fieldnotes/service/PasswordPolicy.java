package com.fieldnotes.service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Server-side password policy, enforced on registration (and any future
 * password-change flow) regardless of client-side validation. Existing
 * passwords are not retroactively rejected at login.
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 10;
    /** BCrypt only uses the first 72 bytes; reject longer input instead of truncating silently. */
    public static final int MAX_BYTES = 72;

    private PasswordPolicy() {
    }

    /** @throws IllegalArgumentException with a user-safe message if the password is too weak */
    public static void validate(String password, String username, String email) {
        if (password == null || password.length() < MIN_LENGTH) {
            throw new IllegalArgumentException(
                    "Password must be at least " + MIN_LENGTH + " characters");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new IllegalArgumentException(
                    "Password must be at most " + MAX_BYTES + " bytes");
        }
        boolean hasLower = false;
        boolean hasUpper = false;
        boolean hasDigit = false;
        for (char c : password.toCharArray()) {
            hasLower |= Character.isLowerCase(c);
            hasUpper |= Character.isUpperCase(c);
            hasDigit |= Character.isDigit(c);
        }
        if (!hasLower || !hasUpper || !hasDigit) {
            throw new IllegalArgumentException(
                    "Password must contain lowercase, uppercase and numeric characters");
        }
        String lowered = password.toLowerCase(Locale.ROOT);
        if (containsIdentifier(lowered, username) || containsIdentifier(lowered, emailLocalPart(email))) {
            throw new IllegalArgumentException("Password must not contain your username or email");
        }
    }

    private static boolean containsIdentifier(String loweredPassword, String identifier) {
        return identifier != null && identifier.trim().length() >= 3
                && loweredPassword.contains(identifier.trim().toLowerCase(Locale.ROOT));
    }

    private static String emailLocalPart(String email) {
        if (email == null) {
            return null;
        }
        int at = email.indexOf('@');
        return at > 0 ? email.substring(0, at) : email;
    }
}
