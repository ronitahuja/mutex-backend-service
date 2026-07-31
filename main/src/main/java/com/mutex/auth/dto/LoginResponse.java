package com.mutex.auth.dto;

public record LoginResponse(
        String token,
        String userId,
        String email,
        String name,
        String role,
        boolean emailVerified,
        boolean phoneVerified,
        String companyName,
        String companyLogoKey,
        String themeColor,
        String tenantId
) {
}
