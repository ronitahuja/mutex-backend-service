package com.mutex.recruiter.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public record McpServerSaveRequest(
        @NotBlank
        @Size(max = 100)
        String serverLabel,

        @Size(max = 131_072)
        String mcpConfig,

        @Size(min = 1, max = 100)
        List<@NotBlank @Size(max = 200) String> selectedTools
) {
}
