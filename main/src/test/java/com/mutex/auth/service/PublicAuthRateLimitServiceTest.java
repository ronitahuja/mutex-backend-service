package com.mutex.auth.service;

import com.mutex.common.exception.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PublicAuthRateLimitServiceTest {
    private ReactiveStringRedisTemplate redisTemplate;
    private PublicAuthRateLimitService service;

    @BeforeEach
    void setUp() {
        redisTemplate = mock(ReactiveStringRedisTemplate.class);
        service = new PublicAuthRateLimitService(redisTemplate);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void allowsAnAttemptAndHashesTheIdentityInTheValkeyKey() {
        when(redisTemplate.execute(
                any(DefaultRedisScript.class),
                anyList(),
                anyList()))
                .thenAnswer(invocation -> {
                    List<String> keys = invocation.getArgument(1);
                    assertEquals(1, keys.size());
                    assertFalse(keys.getFirst().contains(
                            "candidate@example.test"));
                    return Flux.just(1L);
                });

        StepVerifier.create(service.checkAccountLogin(
                        "tenant-1",
                        "Candidate@Example.Test",
                        "recruiter"))
                .verifyComplete();
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void rejectsAnAttemptAboveTheLimit() {
        when(redisTemplate.execute(
                any(DefaultRedisScript.class),
                anyList(),
                anyList()))
                .thenReturn(Flux.just(0L));

        StepVerifier.create(service.checkCandidateOtpVerify(
                        "tenant-1",
                        "opaque-invitation-token"))
                .expectErrorSatisfies(error -> {
                    ApiException apiError = (ApiException) error;
                    assertEquals(
                            HttpStatus.TOO_MANY_REQUESTS,
                            apiError.getStatus());
                    assertEquals(
                            "AUTH_RATE_LIMITED",
                            apiError.getCode());
                })
                .verify();
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void failsClosedWhenValkeyCannotEvaluateTheLimit() {
        when(redisTemplate.execute(
                any(DefaultRedisScript.class),
                anyList(),
                anyList()))
                .thenReturn(Flux.error(
                        new IllegalStateException("valkey unavailable")));

        StepVerifier.create(service.checkPlatformAdminLogin(
                        "admin@example.test"))
                .expectErrorSatisfies(error -> {
                    ApiException apiError = (ApiException) error;
                    assertEquals(
                            HttpStatus.SERVICE_UNAVAILABLE,
                            apiError.getStatus());
                    assertEquals(
                            "AUTH_RATE_LIMIT_UNAVAILABLE",
                            apiError.getCode());
                })
                .verify();
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void doesNotRetryAnAmbiguousRateLimitFailure() {
        when(redisTemplate.execute(
                any(DefaultRedisScript.class),
                anyList(),
                anyList()))
                .thenReturn(Flux.error(new IllegalStateException(
                        "temporary connection failure")));

        StepVerifier.create(service.checkPlatformAdminLogin(
                        "admin@example.test"))
                .expectErrorSatisfies(error -> {
                    ApiException apiError = (ApiException) error;
                    assertEquals(
                            HttpStatus.SERVICE_UNAVAILABLE,
                            apiError.getStatus());
                    assertEquals(
                            "AUTH_RATE_LIMIT_UNAVAILABLE",
                            apiError.getCode());
                })
                .verify();

        verify(redisTemplate, times(1)).execute(
                any(DefaultRedisScript.class),
                anyList(),
                anyList());
    }
}
