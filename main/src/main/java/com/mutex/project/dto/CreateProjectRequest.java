package com.mutex.project.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.List;
import java.util.Map;

public record CreateProjectRequest(
        @NotBlank String name,
        String description,
        String templateId,
        String dockerImage,
        String startCommand,
        List<Map<String, Object>> files
) {
}
