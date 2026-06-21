package com.mutex.ai.dto;

import jakarta.validation.constraints.NotBlank;

public record ChatRequest(
        @NotBlank String message,
        String currentFilePath,
        String model,
        String llmOptionId
) {
}
