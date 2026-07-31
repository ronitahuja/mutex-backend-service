package com.mutex.ai.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChatRequest(
        @NotBlank
        @Size(max = 20_000)
        String message,

        @Size(max = 1_024)
        String currentFilePath,

        @Size(max = 300)
        String model,

        @Size(max = 200)
        String llmOptionId,

        @Size(max = 200)
        String chatSessionId
) {
}
