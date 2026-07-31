package com.mutex.tenant.dto;

import com.mutex.tenant.model.TenantSettings;

public record PublicTenantContextResponse(
        String subdomain,
        String companyName,
        String companyLogoKey,
        String themeColor,
        boolean tenantActive) {

    public static PublicTenantContextResponse from(TenantSettings settings) {
        return new PublicTenantContextResponse(
                settings.getSubdomain(),
                settings.getCompanyName(),
                settings.getCompanyLogoKey(),
                settings.getThemeColor(),
                settings.isTenantActive());
    }
}
