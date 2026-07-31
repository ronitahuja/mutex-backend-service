package com.mutex.recruiter.dto;

import java.time.LocalDateTime;
import java.util.List;

public record McpServerResponse(
        String id,
        String serverLabel,
        String transport,
        String command,
        List<String> args,
        List<String> environmentVariables,
        List<McpToolDto> tools,
        LocalDateTime verifiedAt
) {
}
