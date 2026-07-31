package com.mutex.tenant.dto;

import com.mutex.auth.model.RecruiterUser;

import java.time.LocalDateTime;

public record RecruiterDirectoryResponse(
        String id,
        String tenantId,
        String name,
        String companyEmail,
        String companyWebsite,
        String createdBy,
        String addedByName,
        boolean emailVerified,
        boolean phoneVerified,
        LocalDateTime createdAt) {

    public static RecruiterDirectoryResponse from(
            RecruiterUser recruiter,
            String addedByName) {
        return new RecruiterDirectoryResponse(
                recruiter.getId(),
                recruiter.getTenantId(),
                recruiter.getName(),
                recruiter.getCompanyEmail(),
                recruiter.getCompanyWebsite(),
                recruiter.getCreatedBy(),
                addedByName,
                recruiter.isEmailVerified(),
                recruiter.isPhoneVerified(),
                recruiter.getCreatedAt());
    }
}
