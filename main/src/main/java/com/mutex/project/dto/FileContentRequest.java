package com.mutex.project.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record FileContentRequest(
        @NotBlank
        @Size(max = 2_000_000)
        String content,

        @Size(max = 100)
        String language
) {
}
