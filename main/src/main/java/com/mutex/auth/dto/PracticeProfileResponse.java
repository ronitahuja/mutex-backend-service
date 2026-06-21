package com.mutex.auth.dto;

import java.time.LocalDate;

public record PracticeProfileResponse(
    String id,
    String email,
    String name,
    String college,
    LocalDate dob,
    Integer passoutYear,
    String currentCompany,
    String linkedinProfile,
    String role,
    boolean emailVerified
) implements UserProfile {}
