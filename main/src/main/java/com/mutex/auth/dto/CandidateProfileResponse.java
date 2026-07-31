package com.mutex.auth.dto;

public record CandidateProfileResponse(
        String id,
        String email,
        String name,
        String role,
        boolean emailVerified,
        String tenantId,
        String companyName,
        String companyLogoKey,
        String themeColor
) implements UserProfile {}
