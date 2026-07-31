package com.mutex.recruiter.dto;

import com.mutex.auth.model.TenantUser;
import com.mutex.tenant.model.TenantSettings;

public record TenantBrandingResponse(
        String tenantAdminName,
        String tenantAdminEmail,
        String tenantAdminPhone,
        String companyName,
        String companyLogoKey,
        String themeColor,
        String updatedAt) {

    public static TenantBrandingResponse from(
            TenantUser tenantAdmin,
            TenantSettings settings) {
        return new TenantBrandingResponse(
                tenantAdmin.getName(),
                tenantAdmin.getEmail(),
                tenantAdmin.getPhone(),
                settings.getCompanyName(),
                settings.getCompanyLogoKey(),
                settings.getThemeColor(),
                settings.getUpdatedAt() == null
                        ? null
                        : settings.getUpdatedAt().toString());
    }
}
