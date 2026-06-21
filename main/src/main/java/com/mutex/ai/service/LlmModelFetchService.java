package com.mutex.ai.service;

import com.mutex.recruiter.dto.LlmModelDto;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class LlmModelFetchService {

    private final WebClient webClient = WebClient.builder().build();

    public Mono<List<LlmModelDto>> fetchModels(String provider, String apiKey, String endpoint) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return Mono.error(new IllegalArgumentException("API Key is required to fetch models"));
        }

        return switch (provider.toLowerCase()) {
            case "openai" -> fetchOpenAiModels(apiKey, endpoint);
            case "anthropic" -> fetchAnthropicModels(apiKey);
            case "google", "gemini" -> fetchGeminiModels(apiKey);
            default -> Mono.error(new IllegalArgumentException("Unsupported provider for dynamic model fetching: " + provider));
        };
    }

    private Mono<List<LlmModelDto>> fetchOpenAiModels(String apiKey, String endpoint) {
        String url = (endpoint != null && !endpoint.isEmpty()) ? endpoint : "https://api.openai.com/v1/models";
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
                            .map(id -> new LlmModelDto(id, 131072)) // OpenAI API does not expose max tokens. Allow up to 128k in slider.
                            .collect(Collectors.toList());
                })
                .onErrorResume(e -> {
                    log.error("Failed to fetch OpenAI models", e);
                    return Mono.error(new RuntimeException("Failed to fetch OpenAI models: " + e.getMessage()));
                });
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
                            .map(id -> new LlmModelDto(id, 200000)) // Anthropic API does not expose max tokens. Allow up to 200k.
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
                                int maxTokens = 131072;
                                if (m.containsKey("outputTokenLimit")) {
                                    maxTokens = (Integer) m.get("outputTokenLimit");
                                }
                                return new LlmModelDto(id, maxTokens);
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
