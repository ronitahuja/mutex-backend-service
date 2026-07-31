package com.mutex.ai.service.llm;

import com.mutex.project.model.LlmOption;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

@Component
public class LlmApiFactory {

    public LlmApi createClient(LlmOption option, WebClient.Builder webClientBuilder) {
        if (option == null || option.getProvider() == null || option.getApiKey() == null || option.getApiKey().isEmpty()) {
            throw new IllegalArgumentException("API key not configured for this LLM");
        }

        return switch (option.getProvider().trim().toUpperCase()) {
            case "OPENROUTER" -> new OpenRouterApi(option.getApiKey(), webClientBuilder);
            case "GEMINI", "GOOGLE" -> new GeminiApi(option.getApiKey(), webClientBuilder);
            case "CLAUDE", "ANTHROPIC" -> new ClaudeApi(option.getApiKey(), webClientBuilder);
            default -> new OpenAiApi(
                    option.getApiKey(),
                    webClientBuilder
            );
        };
    }
}
