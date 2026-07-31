package com.mutex.ai.service;

import com.mutex.common.exception.ApiException;
import com.mutex.project.model.LlmOption;
import com.mutex.project.model.ProjectSession;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class TokenQuotaService {
    private static final int DEFAULT_INPUT_LIMIT = 131_072;
    private static final int DEFAULT_OUTPUT_LIMIT = 4_096;
    private static final Duration DEFAULT_TTL = Duration.ofDays(2);
    private static final Duration TTL_BUFFER = Duration.ofHours(1);

    private static final DefaultRedisScript<Long> RESERVE_SCRIPT =
            new DefaultRedisScript<>("""
                    local inputUsed = tonumber(redis.call('GET', KEYS[1]) or '0')
                    local outputUsed = tonumber(redis.call('GET', KEYS[2]) or '0')
                    local inputToAdd = tonumber(ARGV[1])
                    local inputLimit = tonumber(ARGV[2])
                    local outputLimit = tonumber(ARGV[3])
                    local requestedOutput = tonumber(ARGV[4])
                    local ttlSeconds = tonumber(ARGV[5])
                    if inputUsed + inputToAdd > inputLimit then
                      return -1
                    end
                    local outputToReserve = math.min(requestedOutput, outputLimit - outputUsed)
                    if outputToReserve <= 0 then
                      return -2
                    end
                    redis.call('INCRBY', KEYS[1], inputToAdd)
                    redis.call('INCRBY', KEYS[2], outputToReserve)
                    redis.call('EXPIRE', KEYS[1], ttlSeconds)
                    redis.call('EXPIRE', KEYS[2], ttlSeconds)
                    return outputToReserve
                    """, Long.class);

    private final ReactiveStringRedisTemplate redisTemplate;

    public Mono<Reservation> reserve(
            ProjectSession session,
            LlmOption option,
            List<Map<String, Object>> messages,
            String systemPrompt,
            List<Map<String, Object>> tools) {
        int inputLimit = resolveInputLimit(option);
        int outputLimit = resolveOutputLimit(option);
        int estimatedInput = estimateInputTokens(messages, systemPrompt, tools);
        int requestedOutput = outputLimit;
        long ttlSeconds = quotaTtl(session).toSeconds();
        List<String> keys = usageKeys(session, option);

        return redisTemplate.execute(
                        RESERVE_SCRIPT,
                        keys,
                        List.of(
                                Integer.toString(estimatedInput),
                                Integer.toString(inputLimit),
                                Integer.toString(outputLimit),
                                Integer.toString(requestedOutput),
                                Long.toString(ttlSeconds)))
                .next()
                .switchIfEmpty(Mono.error(new ApiException(
                        "AI token quota could not be checked.",
                        HttpStatus.SERVICE_UNAVAILABLE)))
                .flatMap(result -> {
                    if (result == -1L) {
                        return Mono.error(ApiException.forbidden(
                                "Your AI input-token allowance for this challenge has been used."));
                    }
                    if (result == -2L) {
                        return Mono.error(ApiException.forbidden(
                                "Your AI output-token allowance for this challenge has been used."));
                    }
                    return Mono.just(new Reservation(
                            keys.get(0),
                            keys.get(1),
                            estimatedInput,
                            result.intValue(),
                            ttlSeconds));
                });
    }

    public Mono<Void> reconcile(
            Reservation reservation,
            Integer actualInputTokens,
            Integer actualOutputTokens,
            String generatedText) {
        int actualInput = actualInputTokens != null && actualInputTokens >= 0
                ? actualInputTokens
                : reservation.reservedInputTokens();
        int actualOutput = actualOutputTokens != null && actualOutputTokens >= 0
                ? actualOutputTokens
                : estimateTextTokens(generatedText);

        long inputDelta = (long) actualInput - reservation.reservedInputTokens();
        long outputDelta = (long) actualOutput - reservation.reservedOutputTokens();
        return adjust(reservation.inputKey(), inputDelta, reservation.ttlSeconds())
                .then(adjust(reservation.outputKey(), outputDelta, reservation.ttlSeconds()));
    }

    public Mono<Void> release(Reservation reservation) {
        return adjust(
                        reservation.inputKey(),
                        -reservation.reservedInputTokens(),
                        reservation.ttlSeconds())
                .then(adjust(
                        reservation.outputKey(),
                        -reservation.reservedOutputTokens(),
                        reservation.ttlSeconds()));
    }

    int estimateInputTokens(
            List<Map<String, Object>> messages,
            String systemPrompt,
            List<Map<String, Object>> tools) {
        long bytes = utf8Length(systemPrompt);
        if (messages != null) {
            for (Map<String, Object> message : messages) {
                bytes += utf8Length(String.valueOf(
                        message.getOrDefault("role", "")));
                bytes += utf8Length(String.valueOf(
                        message.getOrDefault("content", "")));
                bytes += 32;
            }
        }
        if (tools != null && !tools.isEmpty()) {
            bytes += (long) utf8Length(String.valueOf(tools)) * 2;
        }
        return Math.max(1, (int) Math.min(Integer.MAX_VALUE, bytes));
    }

    private int estimateTextTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return Math.max(1, utf8Length(text));
    }

    private int utf8Length(String value) {
        return value == null
                ? 0
                : value.getBytes(StandardCharsets.UTF_8).length;
    }

    private Mono<Void> adjust(String key, long delta, long ttlSeconds) {
        if (delta == 0) {
            return Mono.empty();
        }
        return redisTemplate.opsForValue()
                .increment(key, delta)
                .flatMap(value -> {
                    Mono<Boolean> normalize = value < 0
                            ? redisTemplate.opsForValue().set(key, "0")
                            : Mono.just(true);
                    return normalize.then(redisTemplate.expire(
                            key,
                            Duration.ofSeconds(ttlSeconds)));
                })
                .then();
    }

    private List<String> usageKeys(ProjectSession session, LlmOption option) {
        String optionIdentity = option.getId() != null && !option.getId().isBlank()
                ? option.getId()
                : option.getProvider() + ":" + option.getModel();
        String digest = HexFormat.of().formatHex(
                MessageDigestHolder.sha256(
                        optionIdentity.getBytes(StandardCharsets.UTF_8)));
        String prefix = "ai:usage:" + session.getId() + ":" + digest.substring(0, 20);
        return List.of(prefix + ":input", prefix + ":output");
    }

    private Duration quotaTtl(ProjectSession session) {
        if (session.getExpiresAt() == null) {
            return DEFAULT_TTL;
        }
        Duration remaining = Duration.between(LocalDateTime.now(), session.getExpiresAt())
                .plus(TTL_BUFFER);
        return remaining.isNegative() || remaining.isZero()
                ? TTL_BUFFER
                : remaining;
    }

    private int resolveInputLimit(LlmOption option) {
        return positiveOrDefault(option.getInputTokenLimit(), DEFAULT_INPUT_LIMIT);
    }

    private int resolveOutputLimit(LlmOption option) {
        return positiveOrDefault(option.getOutputTokenLimit(), DEFAULT_OUTPUT_LIMIT);
    }

    private int positiveOrDefault(Integer value, int fallback) {
        return value != null && value > 0 ? value : fallback;
    }

    public record Reservation(
            String inputKey,
            String outputKey,
            int reservedInputTokens,
            int reservedOutputTokens,
            long ttlSeconds) {
    }

    /**
     * Keeps SHA-256 construction local without introducing a checked exception
     * into the reactive quota path.
     */
    private static final class MessageDigestHolder {
        private static byte[] sha256(byte[] value) {
            try {
                return java.security.MessageDigest.getInstance("SHA-256").digest(value);
            } catch (java.security.NoSuchAlgorithmException exception) {
                throw new IllegalStateException("SHA-256 is unavailable", exception);
            }
        }
    }
}
