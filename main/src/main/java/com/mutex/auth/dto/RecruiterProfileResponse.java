package com.mutex.auth.dto;

public record RecruiterProfileResponse(
    String id,
    String companyEmail,
    String name,
    String companyName,
    String companyWebsite,
    String role,
    boolean emailVerified
) implements UserProfile {}
