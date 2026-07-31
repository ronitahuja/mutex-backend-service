package com.mutex.tenant.dto;

import com.mutex.auth.model.TenantUser;
import com.mutex.tenant.model.TenantSettings;

public record TenantAdminResponse(
        String id,
        String tenantId,
        int active,
        String name,
        String email,
        String phone,
        String companyName,
        String companyLogoKey,
        String themeColor,
        int numberOfAdmins,
        boolean tenantActive,
        String activatedAt,
        String createdBy,
        String role,
        boolean emailVerified,
        boolean phoneVerified,
        String createdAt,
        String updatedAt) {

    public static TenantAdminResponse from(
            TenantUser user,
            TenantSettings settings) {
        return new TenantAdminResponse(
                user.getId(),
                user.getTenantId(),
                user.getActive(),
                user.getName(),
                user.getEmail(),
                user.getPhone(),
                settings.getCompanyName(),
                settings.getCompanyLogoKey(),
                settings.getThemeColor(),
                settings.getNumberOfAdmins(),
                settings.isTenantActive(),
                settings.getActivatedAt() == null
                        ? null
                        : settings.getActivatedAt().toString(),
                user.getCreatedBy(),
                user.getRole().name(),
                user.isEmailVerified(),
                user.isPhoneVerified(),
                user.getCreatedAt() == null
                        ? null
                        : user.getCreatedAt().toString(),
                latestUpdate(user, settings));
    }

    private static String latestUpdate(
            TenantUser user,
            TenantSettings settings) {
        if (user.getUpdatedAt() == null) {
            return settings.getUpdatedAt() == null
                    ? null
                    : settings.getUpdatedAt().toString();
        }
        if (settings.getUpdatedAt() == null
                || user.getUpdatedAt().isAfter(settings.getUpdatedAt())) {
            return user.getUpdatedAt().toString();
        }
        return settings.getUpdatedAt().toString();
    }
}
