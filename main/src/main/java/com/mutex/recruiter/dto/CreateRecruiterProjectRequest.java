package com.mutex.recruiter.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.List;
import java.util.Map;

public record CreateRecruiterProjectRequest(
        @NotBlank String name,
        String description,
        String templateId,
        String dockerImage,
        String startCommand,
        String readme,
        String difficulty,
        List<String> tags,
        String language,
        String category,
        String s3Key,
        int estimatedMinutes,
        Map<String, Object> testCases
) {
}
