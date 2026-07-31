package com.mutex.auth.service;

import com.mutex.common.exception.ApiException;
import lombok.RequiredArgsConstructor;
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

/**
 * Distributed limits for the deliberately public authentication contracts.
 *
 * Raw emails and invitation/onboarding tokens are never used as Valkey keys.
 * A failed Valkey check fails closed because silently bypassing an
 * authentication limit would make outages a security downgrade.
 */
@Service
@RequiredArgsConstructor
public class PublicAuthRateLimitService {
    private static final int LOGIN_ATTEMPTS = 8;
    private static final int OTP_SEND_ATTEMPTS = 3;
    private static final int OTP_VERIFY_ATTEMPTS = 8;
    private static final int ONBOARDING_ATTEMPTS = 8;

    private static final Duration LOGIN_WINDOW = Duration.ofMinutes(15);
    private static final Duration OTP_WINDOW = Duration.ofMinutes(10);
    private static final Duration ONBOARDING_WINDOW =
            Duration.ofMinutes(15);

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
        return redisTemplate.execute(
                        LIMIT_SCRIPT,
                        List.of(key),
                        List.of(
                                Long.toString(window.toSeconds()),
                                Integer.toString(maximumAttempts)))
                .next()
                .switchIfEmpty(Mono.error(unavailable()))
                .flatMap(result -> result == 1L
                        ? Mono.<Void>empty()
                        : Mono.error(new ApiException(
                                "Too many authentication attempts. "
                                        + "Please try again later.",
                                HttpStatus.TOO_MANY_REQUESTS,
                                "AUTH_RATE_LIMITED")))
                .onErrorMap(
                        error -> !(error instanceof ApiException),
                        error -> unavailable());
    }

    private static ApiException unavailable() {
        return new ApiException(
                "Authentication is temporarily unavailable. "
                        + "Please try again.",
                HttpStatus.SERVICE_UNAVAILABLE,
                "AUTH_RATE_LIMIT_UNAVAILABLE");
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
