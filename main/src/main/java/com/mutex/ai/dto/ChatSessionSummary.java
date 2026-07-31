package com.mutex.ai.dto;

import com.mutex.ai.model.ChatSession;

import java.time.LocalDateTime;

public record ChatSessionSummary(
        String id,
        String title,
        String llmOptionId,
        int messageCount,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
    public static ChatSessionSummary from(ChatSession session) {
        return new ChatSessionSummary(
                session.getId(),
                session.getTitle(),
                session.getLlmOptionId(),
                session.getMessages() == null ? 0 : session.getMessages().size(),
                session.getCreatedAt(),
                session.getUpdatedAt());
    }
}
