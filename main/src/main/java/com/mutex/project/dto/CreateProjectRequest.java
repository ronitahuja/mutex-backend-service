package com.mutex.project.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

public record CreateProjectRequest(
        @NotBlank
        @Size(max = 160)
        String name,

        @Size(max = 5_000)
        String description,

        @NotBlank
        @Size(max = 200)
        String projectId,

        @Size(max = 1_024)
        String dockerFilePath,

        @Size(max = 5_000)
        List<Map<String, Object>> files
) {
}
