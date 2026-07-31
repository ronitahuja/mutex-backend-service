package com.mutex.terminal.dto;

import java.time.LocalDateTime;

public record CommandApprovalRequest(
        String projectId,
        String sessionId,
        String candidateEmail,
        String command,
        LocalDateTime requestedAt
) {
}
