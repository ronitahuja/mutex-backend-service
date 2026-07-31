package com.mutex.ai.dto;

import jakarta.validation.constraints.Size;

public record CreateChatSessionRequest(
        @Size(max = 200)
        String llmOptionId) {
}
