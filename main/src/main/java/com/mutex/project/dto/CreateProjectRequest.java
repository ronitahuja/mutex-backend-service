package com.mutex.project.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.List;
import java.util.Map;

public record CreateProjectRequest(
        @NotBlank String name,
        String description,
        String projectId,
        String dockerFilePath,
        List<Map<String, Object>> files
) {
}
