package com.mutex.ai.service;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TokenQuotaServiceTest {

    @Test
    void estimatesInputFromSystemPromptAndAllMessagesConservatively() {
        TokenQuotaService service = new TokenQuotaService(null);

        int estimate = service.estimateInputTokens(
                List.of(
                        Map.of("role", "user", "content", "123456"),
                        Map.of("role", "assistant", "content", "abcdef")),
                "system",
                List.of());

        assertEquals(95, estimate);
    }
}
