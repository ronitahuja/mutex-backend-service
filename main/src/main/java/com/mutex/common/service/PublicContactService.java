package com.mutex.common.service;

import com.mutex.common.dto.PublicContactRequest;
import com.mutex.common.exception.ApiException;
import com.mutex.common.util.EmailUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
@Slf4j
public class PublicContactService {
    private static final int RATE_WINDOW_SECONDS = 3600;
    private static final int EMAIL_LIMIT_PER_WINDOW = 3;
    private static final int GLOBAL_LIMIT_PER_WINDOW = 100;
    private static final int MAX_FALLBACK_EMAIL_BUCKETS = 256;
    private static final int MAX_LOG_SUMMARY_LENGTH = 240;

    private static final Pattern URI_USER_INFO = Pattern.compile(
            "(?i)(\\b(?:redis|rediss)://)[^\\s/@]+@");
    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile(
            "(?i)\\b(password|passwd|pwd|secret|token|api[_-]?key)"
                    + "\\s*[:=]\\s*[^\\s,;]+");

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
    private final InMemoryRateLimiter fallbackRateLimiter =
            new InMemoryRateLimiter(
                    RATE_WINDOW_SECONDS * 1000L,
                    EMAIL_LIMIT_PER_WINDOW,
                    GLOBAL_LIMIT_PER_WINDOW,
                    MAX_FALLBACK_EMAIL_BUCKETS,
                    System::currentTimeMillis);

    @Value("${app.contact.recipient-email}")
    private String recipientEmail;

    public Mono<Void> submit(PublicContactRequest request) {
        if (request.website() != null && !request.website().isBlank()) {
            // Honeypot submissions receive a normal response without sending mail.
            return Mono.empty();
        }

        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        String emailHash = sha256(normalizedEmail);
        List<String> keys = List.of(
                "contact:rate:email:" + emailHash,
                "contact:rate:global");

        return enforceDistributedRateLimit(keys)
                .onErrorResume(
                        error -> !containsApiException(error),
                        error -> {
                            logRateLimitFallback(error);
                            return enforceFallbackRateLimit(emailHash);
                        })
                .then(Mono.defer(() -> sendMessage(
                        request,
                        normalizedEmail)));
    }

    private Mono<Void> enforceDistributedRateLimit(List<String> keys) {
        return Mono.defer(() -> redisTemplate.execute(
                        RATE_LIMIT_SCRIPT,
                        keys,
                        List.of(
                                Integer.toString(RATE_WINDOW_SECONDS),
                                Integer.toString(EMAIL_LIMIT_PER_WINDOW),
                                Integer.toString(GLOBAL_LIMIT_PER_WINDOW)))
                .next()
                .switchIfEmpty(Mono.error(new IllegalStateException(
                        "Rate-limit store returned no result")))
                .flatMap(result -> {
                    if (result == -1L || result == -2L) {
                        return rateLimitError();
                    }
                    return Mono.empty();
                }));
    }

    private Mono<Void> enforceFallbackRateLimit(String emailHash) {
        RateLimitDecision decision = fallbackRateLimiter.tryAcquire(emailHash);
        if (decision == RateLimitDecision.ALLOWED) {
            return Mono.empty();
        }
        return rateLimitError();
    }

    private static Mono<Void> rateLimitError() {
        return Mono.error(new ApiException(
                "Too many contact requests. Please try again later.",
                HttpStatus.TOO_MANY_REQUESTS,
                "CONTACT_RATE_LIMITED"));
    }

    private static void logRateLimitFallback(Throwable error) {
        Throwable cause = rootCause(error);
        log.warn(
                "Contact rate-limit store unavailable; using bounded in-memory "
                        + "fallback: errorType={}, summary={}",
                cause.getClass().getSimpleName(),
                safeErrorSummary(cause));
    }

    private static boolean containsApiException(Throwable error) {
        Throwable current = error;
        int depth = 0;
        while (current != null && depth < 8) {
            if (current instanceof ApiException) {
                return true;
            }
            if (current.getCause() == current) {
                break;
            }
            current = current.getCause();
            depth++;
        }
        return false;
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

    private static String safeErrorSummary(Throwable error) {
        String message = error.getMessage();
        if (message == null || message.isBlank()) {
            return "No additional detail";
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
            return summary.substring(0, MAX_LOG_SUMMARY_LENGTH) + "...";
        }
        return summary;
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

    enum RateLimitDecision {
        ALLOWED,
        EMAIL_LIMIT_REACHED,
        GLOBAL_LIMIT_REACHED
    }

    /**
     * Process-local safety net for short rate-limit store outages. All mutation
     * is guarded by one monitor so the email and global counters are updated as
     * a single operation. The map stores only email hashes and refuses new
     * buckets at capacity rather than evicting active limits.
     */
    static final class InMemoryRateLimiter {
        private final long windowMillis;
        private final int emailLimit;
        private final int globalLimit;
        private final int maxEmailBuckets;
        private final LongSupplier currentTimeMillis;
        private final Map<String, CounterWindow> emailWindows =
                new LinkedHashMap<>();

        private CounterWindow globalWindow;

        InMemoryRateLimiter(
                long windowMillis,
                int emailLimit,
                int globalLimit,
                int maxEmailBuckets,
                LongSupplier currentTimeMillis) {
            this.windowMillis = windowMillis;
            this.emailLimit = emailLimit;
            this.globalLimit = globalLimit;
            this.maxEmailBuckets = maxEmailBuckets;
            this.currentTimeMillis = currentTimeMillis;
        }

        synchronized RateLimitDecision tryAcquire(String emailHash) {
            long now = currentTimeMillis.getAsLong();
            removeExpiredEmailWindows(now);

            if (globalWindow == null || globalWindow.expiresAtMillis <= now) {
                globalWindow = new CounterWindow(now + windowMillis);
            }
            if (globalWindow.count >= globalLimit) {
                return RateLimitDecision.GLOBAL_LIMIT_REACHED;
            }

            CounterWindow emailWindow = emailWindows.get(emailHash);
            if (emailWindow == null) {
                if (emailWindows.size() >= maxEmailBuckets) {
                    return RateLimitDecision.GLOBAL_LIMIT_REACHED;
                }
                emailWindow = new CounterWindow(now + windowMillis);
                emailWindows.put(emailHash, emailWindow);
            }
            if (emailWindow.count >= emailLimit) {
                return RateLimitDecision.EMAIL_LIMIT_REACHED;
            }

            emailWindow.count++;
            globalWindow.count++;
            return RateLimitDecision.ALLOWED;
        }

        private void removeExpiredEmailWindows(long now) {
            Iterator<CounterWindow> iterator = emailWindows.values().iterator();
            while (iterator.hasNext()) {
                if (iterator.next().expiresAtMillis <= now) {
                    iterator.remove();
                }
            }
        }
    }

    private static final class CounterWindow {
        private final long expiresAtMillis;
        private int count;

        private CounterWindow(long expiresAtMillis) {
            this.expiresAtMillis = expiresAtMillis;
        }
    }
}
