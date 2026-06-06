package com.mutex.ai.dto;

public record ChatResponse(
        String role,
        String content,
        String sessionId
) {
}
