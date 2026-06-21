package com.mutex.auth.dto;

public record CandidateProfileResponse(
    String id,
    String email,
    String role
) implements UserProfile {}
