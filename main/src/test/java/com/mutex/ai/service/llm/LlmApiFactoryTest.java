package com.mutex.ai.service.llm;

import com.mutex.project.model.LlmOption;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class LlmApiFactoryTest {

    private final LlmApiFactory factory = new LlmApiFactory();

    @Test
    void createsOpenRouterAdapter() {
        LlmApi client = factory.createClient(
                option("openrouter"),
                WebClient.builder());

        assertInstanceOf(OpenRouterApi.class, client);
        assertInstanceOf(OpenAiApi.class, client);
    }

    @Test
    void recognizesProviderNamesUsedByTheSettingsUi() {
        assertInstanceOf(
                GeminiApi.class,
                factory.createClient(option("google"), WebClient.builder()));
        assertInstanceOf(
                ClaudeApi.class,
                factory.createClient(option("anthropic"), WebClient.builder()));
        assertInstanceOf(
                OpenAiApi.class,
                factory.createClient(option("openai"), WebClient.builder()));
    }

    private LlmOption option(String provider) {
        return LlmOption.builder()
                .provider(provider)
                .apiKey("test-key")
                .model("test/model")
                .build();
    }
}
