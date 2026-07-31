package com.mutex.auth.dto;

public record RecruiterProfileResponse(
    String id,
    String companyEmail,
    String name,
    String companyName,
    String companyLogoKey,
    String themeColor,
    String companyWebsite,
    String role,
    boolean emailVerified,
    boolean phoneVerified
) implements UserProfile {}
