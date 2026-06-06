package com.mutex.auth.dto;

public record AuthResponse(
        String message,
        boolean requiresOtp
) {
}
