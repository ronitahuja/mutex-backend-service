package com.mutex.common.service;

import com.mutex.common.dto.PublicContactRequest;
import com.mutex.common.exception.ApiException;
import com.mutex.common.util.EmailUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class PublicContactService {
    private static final int RATE_WINDOW_SECONDS = 3600;
    private static final int EMAIL_LIMIT_PER_WINDOW = 3;
    private static final int GLOBAL_LIMIT_PER_WINDOW = 100;

    private static final DefaultRedisScript<Long> RATE_LIMIT_SCRIPT =
            new DefaultRedisScript<>("""
                    local emailCount = redis.call('INCR', KEYS[1])
                    if emailCount == 1 then
                      redis.call('EXPIRE', KEYS[1], ARGV[1])
                    end
                    if emailCount > tonumber(ARGV[2]) then
                      return -1
                    end
                    local globalCount = redis.call('INCR', KEYS[2])
                    if globalCount == 1 then
                      redis.call('EXPIRE', KEYS[2], ARGV[1])
                    end
                    if globalCount > tonumber(ARGV[3]) then
                      return -2
                    end
                    return 1
                    """, Long.class);

    private final ReactiveStringRedisTemplate redisTemplate;
    private final EmailUtil emailUtil;

    @Value("${app.contact.recipient-email}")
    private String recipientEmail;

    public Mono<Void> submit(PublicContactRequest request) {
        if (request.website() != null && !request.website().isBlank()) {
            // Honeypot submissions receive a normal response without sending mail.
            return Mono.empty();
        }

        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        List<String> keys = List.of(
                "contact:rate:email:" + sha256(normalizedEmail),
                "contact:rate:global");

        return redisTemplate.execute(
                        RATE_LIMIT_SCRIPT,
                        keys,
                        List.of(
                                Integer.toString(RATE_WINDOW_SECONDS),
                                Integer.toString(EMAIL_LIMIT_PER_WINDOW),
                                Integer.toString(GLOBAL_LIMIT_PER_WINDOW)))
                .next()
                .switchIfEmpty(Mono.error(new ApiException(
                        "The contact service is temporarily unavailable.",
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "CONTACT_UNAVAILABLE")))
                .flatMap(result -> {
                    if (result == -1L || result == -2L) {
                        return Mono.error(new ApiException(
                                "Too many contact requests. Please try again later.",
                                HttpStatus.TOO_MANY_REQUESTS,
                                "CONTACT_RATE_LIMITED"));
                    }
                    return sendMessage(request, normalizedEmail);
                })
                .onErrorMap(
                        error -> !(error instanceof ApiException),
                        error -> new ApiException(
                                "The contact service is temporarily unavailable.",
                                HttpStatus.SERVICE_UNAVAILABLE,
                                "CONTACT_UNAVAILABLE"));
    }

    private Mono<Void> sendMessage(
            PublicContactRequest request,
            String normalizedEmail) {
        String body = """
                New Mutex website contact request

                Name: %s
                Work email: %s
                Company: %s

                Message:
                %s
                """.formatted(
                sanitize(request.name()),
                normalizedEmail,
                sanitize(request.company()),
                sanitize(request.message()));

        return Mono.fromRunnable(() -> emailUtil.sendEmail(
                        recipientEmail,
                        "New Mutex website contact request",
                        body))
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorMap(error -> ApiException.badGateway(
                        "Your message could not be delivered. Please try again."))
                .then();
    }

    private static String sanitize(String value) {
        return value
                .replaceAll("[\\p{Cntrl}&&[^\\r\\n\\t]]", "")
                .trim();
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
