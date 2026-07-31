package com.mutex.project.dto;

public record LlmOptionPublic(
        String id,
        String provider,
        String model,
        java.util.List<String> capabilities,
        Integer inputTokenLimit,
        Integer outputTokenLimit
) {
}
