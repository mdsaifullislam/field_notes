package com.fieldnotes.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

class PasswordPolicyTest {

    @Test
    void acceptsStrongPassword() {
        PasswordPolicy.validate("Password123!", "alice", "alice@example.com");
    }

    @Test
    void rejectsShortOrSimplePasswords() {
        assertThrows(IllegalArgumentException.class,
                () -> PasswordPolicy.validate("Pass1!", "alice", "alice@example.com"));
        assertThrows(IllegalArgumentException.class,
                () -> PasswordPolicy.validate("password123", "alice", "alice@example.com"));
        assertThrows(IllegalArgumentException.class,
                () -> PasswordPolicy.validate("PASSWORD123", "alice", "alice@example.com"));
        assertThrows(IllegalArgumentException.class,
                () -> PasswordPolicy.validate("PasswordOnly", "alice", "alice@example.com"));
    }

    @Test
    void rejectsPasswordContainingUsernameOrEmail() {
        assertThrows(IllegalArgumentException.class,
                () -> PasswordPolicy.validate("AlicePass123", "alice", "alice@example.com"));
    }
}
