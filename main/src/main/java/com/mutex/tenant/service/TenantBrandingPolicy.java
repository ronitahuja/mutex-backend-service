package com.mutex.tenant.service;

import com.mutex.common.exception.ApiException;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class TenantBrandingPolicy {
    private static final Pattern SUBDOMAIN_PATTERN = Pattern.compile(
            "^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$");
    private static final Set<String> RESERVED_SUBDOMAINS = Set.of(
            "admin", "api", "app", "mail", "status", "support", "www");
    private static final Set<String> THEME_COLORS = Set.of(
            "#EA580C",
            "#2563EB",
            "#4F46E5",
            "#7C3AED",
            "#0F766E",
            "#E11D48");

    private TenantBrandingPolicy() {
    }

    public static String requireCompanyName(String value) {
        String companyName = value == null ? "" : value.trim();
        if (companyName.isEmpty()) {
            throw ApiException.badRequest("Company name is required");
        }
        if (companyName.length() > 160) {
            throw ApiException.badRequest("Company name is too long");
        }
        return companyName;
    }

    public static String requireThemeColor(String value) {
        String themeColor = value == null
                ? ""
                : value.trim().toUpperCase(Locale.ROOT);
        if (!THEME_COLORS.contains(themeColor)) {
            throw ApiException.badRequest("Select a supported tenant theme");
        }
        return themeColor;
    }

    public static String requireSubdomain(String value) {
        String subdomain = value == null
                ? ""
                : value.trim().toLowerCase(Locale.ROOT);
        if (!SUBDOMAIN_PATTERN.matcher(subdomain).matches()) {
            throw ApiException.badRequest(
                    "Subdomain must be a DNS label using lowercase letters, "
                            + "numbers, or internal hyphens");
        }
        if (RESERVED_SUBDOMAINS.contains(subdomain)) {
            throw ApiException.badRequest("This subdomain is reserved");
        }
        return subdomain;
    }
}
