package com.mutex.auth.service;

import com.mutex.common.exception.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Distributed limits for the deliberately public authentication contracts.
 *
 * Raw emails and invitation/onboarding tokens are never used as Valkey keys.
 * A failed Valkey check fails closed because silently bypassing an
 * authentication limit would make outages a security downgrade.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PublicAuthRateLimitService {
    private static final int LOGIN_ATTEMPTS = 8;
    private static final int OTP_SEND_ATTEMPTS = 3;
    private static final int OTP_VERIFY_ATTEMPTS = 8;
    private static final int ONBOARDING_ATTEMPTS = 8;

    private static final Duration LOGIN_WINDOW = Duration.ofMinutes(15);
    private static final Duration OTP_WINDOW = Duration.ofMinutes(10);
    private static final Duration ONBOARDING_WINDOW =
            Duration.ofMinutes(15);
    private static final int MAX_LOG_SUMMARY_LENGTH = 240;

    private static final Pattern URI_USER_INFO = Pattern.compile(
            "(?i)(\\b(?:redis|rediss)://)[^\\s/@]+@");
    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile(
            "(?i)\\b(password|passwd|pwd|secret|token|api[_-]?key)"
                    + "\\s*[:=]\\s*[^\\s,;]+");

    private static final DefaultRedisScript<Long> LIMIT_SCRIPT =
            new DefaultRedisScript<>("""
                    local count = redis.call('INCR', KEYS[1])
                    if count == 1 then
                      redis.call('EXPIRE', KEYS[1], ARGV[1])
                    end
                    if count > tonumber(ARGV[2]) then
                      return 0
                    end
                    return 1
                    """, Long.class);

    private final ReactiveStringRedisTemplate redisTemplate;

    public Mono<Void> checkAccountLogin(
            String tenantId,
            String email,
            String accountType) {
        return check(
                "login-" + safeAction(accountType),
                required(tenantId) + ":" + normalizeEmail(email),
                LOGIN_ATTEMPTS,
                LOGIN_WINDOW);
    }

    public Mono<Void> checkPlatformAdminLogin(String email) {
        return check(
                "login-admin",
                normalizeEmail(email),
                LOGIN_ATTEMPTS,
                LOGIN_WINDOW);
    }

    public Mono<Void> checkCandidateOtpSend(
            String tenantId,
            String invitationToken) {
        return check(
                "candidate-otp-send",
                required(tenantId) + ":" + required(invitationToken),
                OTP_SEND_ATTEMPTS,
                OTP_WINDOW);
    }

    public Mono<Void> checkCandidateOtpVerify(
            String tenantId,
            String invitationToken) {
        return check(
                "candidate-otp-verify",
                required(tenantId) + ":" + required(invitationToken),
                OTP_VERIFY_ATTEMPTS,
                OTP_WINDOW);
    }

    public Mono<Void> checkOnboarding(
            String tenantId,
            String onboardingToken) {
        return check(
                "onboarding",
                required(tenantId) + ":" + required(onboardingToken),
                ONBOARDING_ATTEMPTS,
                ONBOARDING_WINDOW);
    }

    Mono<Void> check(
            String action,
            String subject,
            int maximumAttempts,
            Duration window) {
        String key = "security:rate:"
                + safeAction(action)
                + ":"
                + sha256(required(subject));
        Mono<Long> limitResult = redisTemplate.execute(
                        LIMIT_SCRIPT,
                        List.of(key),
                        List.of(
                                Long.toString(window.toSeconds()),
                                Integer.toString(maximumAttempts)))
                .next()
                .switchIfEmpty(Mono.error(new IllegalStateException(
                        "The authentication rate-limit script returned no result")));

        return limitResult
                .flatMap(result -> result == 1L
                        ? Mono.<Void>empty()
                        : Mono.error(new ApiException(
                                "Too many authentication attempts. "
                                        + "Please try again later.",
                                HttpStatus.TOO_MANY_REQUESTS,
                                "AUTH_RATE_LIMITED")))
                .onErrorMap(
                        error -> !(error instanceof ApiException),
                        error -> {
                            log.warn(
                                    "Authentication rate-limit store failed: action={}, reason={}",
                                    action,
                                    failureSummary(error));
                            return unavailable(error);
                        });
    }

    private static ApiException unavailable(Throwable cause) {
        return new ApiException(
                "Authentication is temporarily unavailable. "
                        + "Please try again.",
                HttpStatus.SERVICE_UNAVAILABLE,
                "AUTH_RATE_LIMIT_UNAVAILABLE",
                cause);
    }

    private static String failureSummary(Throwable error) {
        Throwable cause = rootCause(error);
        String message = cause.getMessage();
        if (message == null || message.isBlank()) {
            return cause.getClass().getSimpleName();
        }

        String summary = URI_USER_INFO.matcher(message)
                .replaceAll("$1[redacted]@");
        summary = SECRET_ASSIGNMENT.matcher(summary)
                .replaceAll("$1=[redacted]");
        summary = summary
                .replace('\r', ' ')
                .replace('\n', ' ')
                .replace('\t', ' ')
                .trim();
        if (summary.length() > MAX_LOG_SUMMARY_LENGTH) {
            summary = summary.substring(0, MAX_LOG_SUMMARY_LENGTH) + "...";
        }
        return cause.getClass().getSimpleName() + ": " + summary;
    }

    private static Throwable rootCause(Throwable error) {
        Throwable current = error;
        int depth = 0;
        while (current.getCause() != null
                && current.getCause() != current
                && depth < 8) {
            current = current.getCause();
            depth++;
        }
        return current;
    }

    private static String normalizeEmail(String email) {
        return required(email).toLowerCase(Locale.ROOT);
    }

    private static String required(String value) {
        if (value == null || value.isBlank()) {
            throw ApiException.badRequest(
                    "Authentication scope is incomplete");
        }
        return value.trim();
    }

    private static String safeAction(String value) {
        return required(value)
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9-]", "-");
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 is unavailable",
                    exception);
        }
    }
}
