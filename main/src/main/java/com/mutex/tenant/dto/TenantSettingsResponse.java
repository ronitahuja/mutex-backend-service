package com.mutex.tenant.dto;

import com.mutex.tenant.model.TenantSettings;

public record TenantSettingsResponse(
        String id,
        String subdomain,
        String companyName,
        String companyLogoKey,
        String themeColor,
        int numberOfAdmins,
        boolean tenantActive,
        String activatedAt,
        String createdAt,
        String updatedAt) {

    public static TenantSettingsResponse from(TenantSettings settings) {
        return new TenantSettingsResponse(
                settings.getId(),
                settings.getSubdomain(),
                settings.getCompanyName(),
                settings.getCompanyLogoKey(),
                settings.getThemeColor(),
                settings.getNumberOfAdmins(),
                settings.isTenantActive(),
                asString(settings.getActivatedAt()),
                asString(settings.getCreatedAt()),
                asString(settings.getUpdatedAt()));
    }

    private static String asString(java.time.LocalDateTime value) {
        return value == null ? null : value.toString();
    }
}
