package com.fieldnotes.service;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoginAttemptServiceTest {

    private static class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-11T00:00:00Z");

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
        void advance(Duration duration) { now = now.plus(duration); }
    }

    private LoginAttemptService service(MutableClock clock) {
        return new LoginAttemptService(3, 5, Duration.ofMinutes(15),
                Duration.ofMinutes(15), Duration.ofMinutes(60), clock);
    }

    @Test
    void locksAccountAfterThresholdThenExpires() {
        MutableClock clock = new MutableClock();
        LoginAttemptService service = service(clock);
        for (int i = 0; i < 3; i++) {
            service.recordFailure("Alice", "203.0.113.1");
        }
        // Account lock applies from any IP and is case-insensitive.
        LoginAttemptService.TooManyLoginAttemptsException ex = assertThrows(
                LoginAttemptService.TooManyLoginAttemptsException.class,
                () -> service.checkAllowed("alice", "198.51.100.9"));
        assertTrue(ex.getRetryAfterSeconds() > 0);

        clock.advance(Duration.ofMinutes(16));
        service.checkAllowed("alice", "198.51.100.9"); // must not throw
    }

    @Test
    void locksIpAfterThresholdAcrossAccounts() {
        MutableClock clock = new MutableClock();
        LoginAttemptService service = service(clock);
        for (int i = 0; i < 5; i++) {
            service.recordFailure("user" + i, "203.0.113.7");
        }
        assertThrows(LoginAttemptService.TooManyLoginAttemptsException.class,
                () -> service.checkAllowed("someone-else", "203.0.113.7"));
    }

    @Test
    void successClearsAccountCounter() {
        MutableClock clock = new MutableClock();
        LoginAttemptService service = service(clock);
        service.recordFailure("bob", "203.0.113.2");
        service.recordFailure("bob", "203.0.113.2");
        service.recordSuccess("bob");
        service.recordFailure("bob", "203.0.113.2");
        service.recordFailure("bob", "203.0.113.2");
        service.checkAllowed("bob", "203.0.113.2"); // must not throw
    }
}
