package com.mutex.recruiter.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record McpToolsRequest(
        @NotBlank(message = "MCP configuration is required")
        @Size(
                max = 131_072,
                message = "MCP configuration is too large")
        String mcpConfig
) {
}
