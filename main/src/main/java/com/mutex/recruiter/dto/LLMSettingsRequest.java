package com.mutex.recruiter.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

public record LLMSettingsRequest(
        @NotBlank String provider,
        @NotBlank String model,
        String apiKey,
        String endpoint,
        String secretKey,
        List<String> capabilities,
        Integer maxTokens,
        boolean screenRecordingEnabled
) {
}
