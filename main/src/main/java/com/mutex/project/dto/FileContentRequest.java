package com.mutex.project.dto;

import jakarta.validation.constraints.NotBlank;

public record FileContentRequest(
        @NotBlank String content,
        String language
) {
}
