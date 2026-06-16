package com.mutex.recruiter.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.List;
import java.util.Map;

public record CreateRecruiterProjectRequest(
        @NotBlank String name,
        String description,
        String projectId,
        String dockerFilePath,
        String readme,
        String difficulty,
        List<String> tags,
        List<String> languages,
        String category,
        String projectS3Key,
        int estimatedMinutes,
        Map<String, Object> testCases
) {
}
