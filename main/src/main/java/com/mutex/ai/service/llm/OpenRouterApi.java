package com.mutex.ai.service.llm;

import org.springframework.web.reactive.function.client.WebClient;

import java.util.Map;

/**
 * OpenRouter exposes an OpenAI-compatible chat-completions API. Keeping it as a
 * named adapter makes provider selection explicit while reusing the established
 * streaming and tool-call parser.
 */
public class OpenRouterApi extends OpenAiApi {

    private static final String BASE_URL = "https://openrouter.ai/api/v1";

    public OpenRouterApi(String apiKey, WebClient.Builder webClientBuilder) {
        super(
                apiKey,
                BASE_URL,
                webClientBuilder,
                Map.of("X-OpenRouter-Title", "Mutex"));
    }

    @Override
    protected void customizeRequestBody(Map<String, Object> requestBody) {
        requestBody.put(
                "provider",
                Map.of("require_parameters", true));
    }
}
