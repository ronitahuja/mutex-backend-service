package com.mutex.project.dto;

import com.mutex.project.model.ProjectFile;
import java.time.LocalDateTime;
import java.util.List;

public record ProjectResponse(
    String id,
    String userId,
    String userRole,
    String templateId,
    String name,
    String description,
    String s3Key,
    String dockerImage,
    String startCommand,
    String status,
    long elapsedSeconds,
    LocalDateTime createdAt,
    LocalDateTime updatedAt,
    LocalDateTime submittedAt
) {}
