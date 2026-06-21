package com.mutex.project.dto;

import java.time.LocalDateTime;

public record ProjectResponse(
        String id,
        String userId,
        String userRole,
        String projectId,
        String name,
        String description,
        String projectS3Key,
        String dockerFilePath,
        String status,
        long elapsedSeconds,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime submittedAt,
        java.util.List<LlmOptionPublic> llmOptions
) {
}
