package com.mutex.project.dto;

import java.time.LocalDateTime;

public record ProjectResponse(
        String id,
        String userId,
        String userRole,
        String projectId,
        String name,
        String description,
        String projectArchiveKey,
        String dockerFilePath,
        String status,
        long elapsedSeconds,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime submittedAt,
        LocalDateTime expiresAt,
        long remainingSeconds,
        java.util.List<LlmOptionPublic> llmOptions
) {
}
