package com.mutex.ai.service;

import com.mutex.common.exception.ApiException;
import com.mutex.recruiter.dto.LlmModelDto;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@Slf4j
public class LlmModelFetchService {
    private static final String OPENAI_MODELS_URL =
            "https://api.openai.com/v1/models";

    private static final String OPENROUTER_MODELS_URL =
            "https://openrouter.ai/api/v1/models?output_modalities=text";
    private static final int DEFAULT_INPUT_TOKEN_LIMIT = 131_072;
    private static final int DEFAULT_OUTPUT_TOKEN_LIMIT = 16_384;
    private static final int DEFAULT_ANTHROPIC_INPUT_LIMIT = 200_000;
    private static final int DEFAULT_ANTHROPIC_OUTPUT_LIMIT = 8_192;
    private static final int MAX_MODEL_CATALOG_BYTES = 8 * 1024 * 1024;
    private static final int OPENROUTER_TRANSPORT_RETRIES = 1;
    private static final Duration OPENROUTER_RETRY_BACKOFF =
            Duration.ofMillis(500);

    private final WebClient webClient;

    public LlmModelFetchService(WebClient.Builder webClientBuilder) {
        ExchangeStrategies exchangeStrategies = ExchangeStrategies.builder()
                .codecs(configurer -> configurer.defaultCodecs()
                        .maxInMemorySize(MAX_MODEL_CATALOG_BYTES))
                .build();
        this.webClient = webClientBuilder.clone()
                .exchangeStrategies(exchangeStrategies)
                .build();
    }

    public Mono<List<LlmModelDto>> fetchModels(String provider, String apiKey, String endpoint) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return Mono.error(new IllegalArgumentException("API Key is required to fetch models"));
        }
        if (provider == null || provider.trim().isEmpty()) {
            return Mono.error(new IllegalArgumentException("Provider is required to fetch models"));
        }

        return switch (provider.trim().toLowerCase(Locale.ROOT)) {
            case "openai" -> fetchOpenAiModels(apiKey, endpoint);
            case "openrouter" -> fetchOpenRouterModels(apiKey);
            case "anthropic" -> fetchAnthropicModels(apiKey);
            case "google", "gemini" -> fetchGeminiModels(apiKey);
            default -> Mono.error(new IllegalArgumentException("Unsupported provider for dynamic model fetching: " + provider));
        };
    }

    private Mono<List<LlmModelDto>> fetchOpenRouterModels(String apiKey) {
        return webClient.get()
                .uri(OPENROUTER_MODELS_URL)
                .header("Authorization", "Bearer " + apiKey)
                .header("X-OpenRouter-Title", "Mutex")
                .exchangeToMono(response -> {
                    if (response.statusCode().is2xxSuccessful()) {
                        return response.bodyToMono(Map.class);
                    }

                    int status = response.statusCode().value();
                    log.warn("OpenRouter model catalog returned HTTP {}", status);
                    return response.releaseBody()
                            .then(Mono.error(openRouterStatusException(status)));
                })
                .map(this::parseOpenRouterModels)
                .retryWhen(Retry.backoff(
                                OPENROUTER_TRANSPORT_RETRIES,
                                OPENROUTER_RETRY_BACKOFF)
                        .filter(WebClientRequestException.class::isInstance)
                        .doBeforeRetry(signal -> log.warn(
                                "Retrying OpenRouter model catalog after {}",
                                signal.failure().getClass().getSimpleName()))
                        .onRetryExhaustedThrow(
                                (spec, signal) -> signal.failure()))
                .onErrorMap(
                        error -> !(error instanceof ApiException),
                        this::openRouterTransportException);
    }

    ApiException openRouterStatusException(int status) {
        return switch (status) {
            case 400 -> ApiException.badRequest(
                    "OpenRouter rejected the model-catalog request.");
            case 401 -> ApiException.badRequest(
                    "OpenRouter rejected the API key. Check that it is valid and active.");
            case 402 -> ApiException.badRequest(
                    "The OpenRouter account has insufficient credits.");
            case 403 -> ApiException.badRequest(
                    "The OpenRouter API key does not have permission to list models.");
            case 429 -> new ApiException(
                    "OpenRouter rate limit reached. Please retry shortly.",
                    HttpStatus.TOO_MANY_REQUESTS);
            default -> new ApiException(
                    "OpenRouter model service is currently unavailable.",
                    HttpStatus.BAD_GATEWAY);
        };
    }

    private ApiException openRouterTransportException(Throwable error) {
        if (hasCause(error, DataBufferLimitException.class)) {
            log.warn(
                    "OpenRouter model catalog exceeded the {} byte response limit",
                    MAX_MODEL_CATALOG_BYTES);
            return new ApiException(
                    "OpenRouter returned a model catalog larger than the safe response limit.",
                    HttpStatus.BAD_GATEWAY);
        }

        log.warn(
                "OpenRouter model catalog request failed: {}",
                error.getClass().getSimpleName());
        return new ApiException(
                "Could not reach the OpenRouter model service.",
                HttpStatus.BAD_GATEWAY);
    }

    private boolean hasCause(Throwable error, Class<? extends Throwable> causeType) {
        Throwable current = error;
        while (current != null) {
            if (causeType.isInstance(current)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    List<LlmModelDto> parseOpenRouterModels(Map<?, ?> response) {
        Object rawData = response.get("data");
        if (!(rawData instanceof List<?> data)) {
            return List.of();
        }

        return data.stream()
                .filter(Map.class::isInstance)
                .map(item -> (Map<String, Object>) item)
                .filter(item -> item.get("id") instanceof String)
                .map(item -> new LlmModelDto(
                        (String) item.get("id"),
                        openRouterInputTokenLimit(item),
                        openRouterOutputTokenLimit(item)))
                .sorted((first, second) -> first.getId().compareTo(second.getId()))
                .toList();
    }

    private int openRouterInputTokenLimit(Map<String, Object> model) {
        Integer contextLength = positiveInt(model.get("context_length"));
        return contextLength != null ? contextLength : DEFAULT_INPUT_TOKEN_LIMIT;
    }

    private int openRouterOutputTokenLimit(Map<String, Object> model) {
        Object topProvider = model.get("top_provider");
        if (topProvider instanceof Map<?, ?> providerMetadata) {
            Integer maxCompletionTokens = positiveInt(
                    providerMetadata.get("max_completion_tokens"));
            if (maxCompletionTokens != null) {
                return maxCompletionTokens;
            }
        }
        return Math.min(openRouterInputTokenLimit(model), DEFAULT_OUTPUT_TOKEN_LIMIT);
    }

    private Integer positiveInt(Object value) {
        if (!(value instanceof Number number)) {
            return null;
        }
        long candidate = number.longValue();
        if (candidate <= 0) {
            return null;
        }
        return (int) Math.min(candidate, Integer.MAX_VALUE);
    }

    private Mono<List<LlmModelDto>> fetchOpenAiModels(String apiKey, String endpoint) {
        String url = requireSafeOpenAiModelsEndpoint(endpoint);
        return webClient.get()
                .uri(url)
                .header("Authorization", "Bearer " + apiKey)
                .retrieve()
                .bodyToMono(Map.class)
                .map(response -> {
                    List<Map<String, Object>> data = (List<Map<String, Object>>) response.get("data");
                    return data.stream()
                            .map(m -> (String) m.get("id"))
                            .filter(id -> id.contains("gpt") || id.contains("o1") || id.contains("o3")) // Filter to mostly chat models
                            .sorted()
                            // The models endpoint does not expose these limits.
                            .map(id -> new LlmModelDto(
                                    id,
                                    DEFAULT_INPUT_TOKEN_LIMIT,
                                    DEFAULT_OUTPUT_TOKEN_LIMIT))
                            .collect(Collectors.toList());
                })
                .onErrorResume(e -> {
                    log.error("Failed to fetch OpenAI models", e);
                    return Mono.error(new RuntimeException("Failed to fetch OpenAI models: " + e.getMessage()));
                });
    }

    static String requireSafeOpenAiModelsEndpoint(String endpoint) {
        if (endpoint == null || endpoint.isBlank()) {
            return OPENAI_MODELS_URL;
        }

        final URI uri;
        try {
            uri = new URI(endpoint.trim());
        } catch (URISyntaxException exception) {
            throw ApiException.badRequest(
                    "The model-catalog endpoint is invalid.");
        }

        boolean safe = "https".equalsIgnoreCase(uri.getScheme())
                && "api.openai.com".equalsIgnoreCase(uri.getHost())
                && (uri.getPort() == -1 || uri.getPort() == 443)
                && "/v1/models".equals(uri.getPath())
                && uri.getRawUserInfo() == null
                && uri.getRawQuery() == null
                && uri.getRawFragment() == null;
        if (!safe) {
            throw ApiException.badRequest(
                    "Only the official HTTPS OpenAI model-catalog "
                            + "endpoint is supported.");
        }
        return OPENAI_MODELS_URL;
    }

    private Mono<List<LlmModelDto>> fetchAnthropicModels(String apiKey) {
        return webClient.get()
                .uri("https://api.anthropic.com/v1/models")
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .retrieve()
                .bodyToMono(Map.class)
                .map(response -> {
                    List<Map<String, Object>> data = (List<Map<String, Object>>) response.get("data");
                    return data.stream()
                            .map(m -> (String) m.get("id"))
                            .sorted()
                            // The models endpoint does not expose these limits.
                            .map(id -> new LlmModelDto(
                                    id,
                                    DEFAULT_ANTHROPIC_INPUT_LIMIT,
                                    DEFAULT_ANTHROPIC_OUTPUT_LIMIT))
                            .collect(Collectors.toList());
                })
                .onErrorResume(e -> {
                    log.error("Failed to fetch Anthropic models", e);
                    return Mono.error(new RuntimeException("Failed to fetch Anthropic models: " + e.getMessage()));
                });
    }

    private Mono<List<LlmModelDto>> fetchGeminiModels(String apiKey) {
        return webClient.get()
                .uri("https://generativelanguage.googleapis.com/v1beta/models?key=" + apiKey)
                .retrieve()
                .bodyToMono(Map.class)
                .map(response -> {
                    List<Map<String, Object>> models = (List<Map<String, Object>>) response.get("models");
                    return models.stream()
                            .filter(m -> {
                                String name = (String) m.get("name");
                                return name != null && name.contains("gemini");
                            })
                            .map(m -> {
                                String id = ((String) m.get("name")).replace("models/", "");
                                Integer inputLimit = positiveInt(m.get("inputTokenLimit"));
                                Integer outputLimit = positiveInt(m.get("outputTokenLimit"));
                                return new LlmModelDto(
                                        id,
                                        inputLimit != null
                                                ? inputLimit
                                                : DEFAULT_INPUT_TOKEN_LIMIT,
                                        outputLimit != null
                                                ? outputLimit
                                                : DEFAULT_OUTPUT_TOKEN_LIMIT);
                            })
                            .sorted((a, b) -> a.getId().compareTo(b.getId()))
                            .collect(Collectors.toList());
                })
                .onErrorResume(e -> {
                    log.error("Failed to fetch Gemini models", e);
                    return Mono.error(new RuntimeException("Failed to fetch Gemini models: " + e.getMessage()));
                });
    }
}
