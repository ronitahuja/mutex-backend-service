package com.mutex.auth.dto;

public record CandidateInvitationAvailability(
        boolean ready,
        String message,
        String companyName,
        String companyLogoKey,
        String themeColor
) {
}
