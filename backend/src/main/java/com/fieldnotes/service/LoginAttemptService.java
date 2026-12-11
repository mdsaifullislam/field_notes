package com.fieldnotes.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory login throttling: failed attempts are counted per account and
 * per source IP. Reaching a threshold locks that key for a backoff period
 * that doubles on each subsequent lockout (capped). State is per-instance,
 * so multi-instance deployments need a shared store (e.g. Redis) instead.
 */
@Service
public class LoginAttemptService {

    /** Thrown when a login is attempted while the account or IP is locked. */
    public static class TooManyLoginAttemptsException extends RuntimeException {
        private final long retryAfterSeconds;

        public TooManyLoginAttemptsException(long retryAfterSeconds) {
            super("Too many failed login attempts. Please try again later.");
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public long getRetryAfterSeconds() {
            return retryAfterSeconds;
        }
    }

    private static class AttemptState {
        int failures;
        int lockouts;
        Instant windowStart;
        Instant lockedUntil;
    }

    private final ConcurrentHashMap<String, AttemptState> attempts = new ConcurrentHashMap<>();
    private final int maxAccountFailures;
    private final int maxIpFailures;
    private final Duration failureWindow;
    private final Duration baseLockout;
    private final Duration maxLockout;
    private final Clock clock;

    @Autowired
    public LoginAttemptService(
            @Value("${app.login-throttle.max-account-failures:5}") int maxAccountFailures,
            @Value("${app.login-throttle.max-ip-failures:20}") int maxIpFailures,
            @Value("${app.login-throttle.failure-window-minutes:15}") long failureWindowMinutes,
            @Value("${app.login-throttle.base-lockout-minutes:15}") long baseLockoutMinutes,
            @Value("${app.login-throttle.max-lockout-minutes:60}") long maxLockoutMinutes) {
        this(maxAccountFailures, maxIpFailures,
                Duration.ofMinutes(failureWindowMinutes),
                Duration.ofMinutes(baseLockoutMinutes),
                Duration.ofMinutes(maxLockoutMinutes),
                Clock.systemUTC());
    }

    LoginAttemptService(int maxAccountFailures, int maxIpFailures, Duration failureWindow,
                        Duration baseLockout, Duration maxLockout, Clock clock) {
        this.maxAccountFailures = maxAccountFailures;
        this.maxIpFailures = maxIpFailures;
        this.failureWindow = failureWindow;
        this.baseLockout = baseLockout;
        this.maxLockout = maxLockout;
        this.clock = clock;
    }

    /** Reject the attempt up front if the account or the IP is locked out. */
    public void checkAllowed(String account, String ip) {
        Instant now = clock.instant();
        long retryAfter = Math.max(lockedSecondsRemaining(accountKey(account), now),
                lockedSecondsRemaining(ipKey(ip), now));
        if (retryAfter > 0) {
            throw new TooManyLoginAttemptsException(retryAfter);
        }
    }

    public void recordFailure(String account, String ip) {
        Instant now = clock.instant();
        recordFailure(accountKey(account), maxAccountFailures, now);
        recordFailure(ipKey(ip), maxIpFailures, now);
        pruneIfNeeded(now);
    }

    /** A successful login clears the account counter (the IP counter is kept). */
    public void recordSuccess(String account) {
        attempts.remove(accountKey(account));
    }

    private void recordFailure(String key, int maxFailures, Instant now) {
        AttemptState state = attempts.computeIfAbsent(key, k -> new AttemptState());
        synchronized (state) {
            if (state.lockedUntil != null && now.isBefore(state.lockedUntil)) {
                return; // already locked; checkAllowed rejects before authentication
            }
            if (state.windowStart == null || now.isAfter(state.windowStart.plus(failureWindow))) {
                state.windowStart = now;
                state.failures = 0;
            }
            state.failures++;
            if (state.failures >= maxFailures) {
                long multiplier = 1L << Math.min(state.lockouts, 10);
                Duration lockout = baseLockout.multipliedBy(multiplier);
                if (lockout.compareTo(maxLockout) > 0) {
                    lockout = maxLockout;
                }
                state.lockedUntil = now.plus(lockout);
                state.lockouts++;
                state.failures = 0;
                state.windowStart = null;
            }
        }
    }

    private long lockedSecondsRemaining(String key, Instant now) {
        AttemptState state = attempts.get(key);
        if (state == null) {
            return 0;
        }
        synchronized (state) {
            if (state.lockedUntil != null && now.isBefore(state.lockedUntil)) {
                return Math.max(1, Duration.between(now, state.lockedUntil).getSeconds());
            }
            return 0;
        }
    }

    /** Bound memory: drop states whose window and lockout have both expired. */
    private void pruneIfNeeded(Instant now) {
        if (attempts.size() < 10_000) {
            return;
        }
        attempts.entrySet().removeIf(entry -> {
            AttemptState state = entry.getValue();
            synchronized (state) {
                boolean lockExpired = state.lockedUntil == null || now.isAfter(state.lockedUntil);
                boolean windowExpired = state.windowStart == null
                        || now.isAfter(state.windowStart.plus(failureWindow));
                return lockExpired && windowExpired;
            }
        });
    }

    private String accountKey(String account) {
        return "account:" + (account == null ? "" : account.trim().toLowerCase(Locale.ROOT));
    }

    private String ipKey(String ip) {
        return "ip:" + (ip == null || ip.isBlank() ? "unknown" : ip.trim());
    }
}
