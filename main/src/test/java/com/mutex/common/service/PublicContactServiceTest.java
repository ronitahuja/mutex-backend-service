package com.mutex.common.service;

import com.mutex.common.dto.PublicContactRequest;
import com.mutex.common.exception.ApiException;
import com.mutex.common.util.EmailUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PublicContactServiceTest {
    private ReactiveStringRedisTemplate redisTemplate;
    private EmailUtil emailUtil;
    private PublicContactService service;

    @BeforeEach
    void setUp() {
        redisTemplate = mock(ReactiveStringRedisTemplate.class);
        emailUtil = mock(EmailUtil.class);
        service = new PublicContactService(redisTemplate, emailUtil);
        ReflectionTestUtils.setField(
                service,
                "recipientEmail",
                "contact@mutex.test");
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void validRequestIsRateLimitedThenDelivered() {
        when(redisTemplate.execute(
                any(DefaultRedisScript.class),
                anyList(),
                anyList()))
                .thenReturn(Flux.just(1L));

        StepVerifier.create(service.submit(request("")))
                .verifyComplete();

        verify(emailUtil).sendEmail(
                "contact@mutex.test",
                "New Mutex website contact request",
                """
                        New Mutex website contact request

                        Name: Ada Lovelace
                        Work email: ada@example.com
                        Company: Analytical Engines

                        Message:
                        Please contact our hiring team.
                        """);
    }

    @Test
    void honeypotRequestReturnsSuccessWithoutRedisOrEmail() {
        StepVerifier.create(service.submit(request("bot.example")))
                .verifyComplete();

        verify(redisTemplate, never()).execute(
                any(DefaultRedisScript.class),
                anyList(),
                anyList());
        verify(emailUtil, never()).sendEmail(
                any(),
                any(),
                any());
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void repeatedRequestReturnsRateLimitError() {
        when(redisTemplate.execute(
                any(DefaultRedisScript.class),
                anyList(),
                anyList()))
                .thenReturn(Flux.just(-1L));

        StepVerifier.create(service.submit(request("")))
                .expectErrorSatisfies(error -> {
                    ApiException apiError = (ApiException) error;
                    assertEquals(
                            HttpStatus.TOO_MANY_REQUESTS,
                            apiError.getStatus());
                    assertEquals(
                            "CONTACT_RATE_LIMITED",
                            apiError.getCode());
                })
                .verify();

        verify(emailUtil, never()).sendEmail(
                any(),
                any(),
                any());
    }

    private static PublicContactRequest request(String website) {
        return new PublicContactRequest(
                "Ada Lovelace",
                "ADA@EXAMPLE.COM",
                "Analytical Engines",
                "Please contact our hiring team.",
                website);
    }
}
