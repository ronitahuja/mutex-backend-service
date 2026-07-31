package com.mutex.auth.dto;

public record CandidateLoginResponse(
        String token,
        String userId,
        String email,
        String name,
        String role,
        boolean emailVerified,
        String projectId,
        String companyName,
        String companyLogoKey,
        String themeColor,
        String tenantId
) {
}
