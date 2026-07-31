package com.mutex.common.email;

import com.mutex.tenant.model.TenantSettings;

import java.util.Locale;
import java.util.Set;

public record EmailBranding(
        String companyName,
        String themeColor,
        InlineLogo logo) {
    private static final String PLATFORM_NAME = "Mutex";
    private static final Set<String> SAFE_THEME_COLORS = Set.of(
            "#EA580C",
            "#2563EB",
            "#4F46E5",
            "#7C3AED",
            "#0F766E",
            "#E11D48");

    public EmailBranding {
        companyName = normalizedCompanyName(companyName);
        themeColor = normalizedThemeColor(themeColor);
    }

    public static EmailBranding platform() {
        return new EmailBranding(
                PLATFORM_NAME,
                TenantSettings.DEFAULT_THEME_COLOR,
                null);
    }

    public EmailBranding withLogo(InlineLogo inlineLogo) {
        return new EmailBranding(companyName, themeColor, inlineLogo);
    }

    private static String normalizedCompanyName(String value) {
        if (value == null || value.isBlank()) {
            return PLATFORM_NAME;
        }
        return value.trim();
    }

    private static String normalizedThemeColor(String value) {
        if (value == null) {
            return TenantSettings.DEFAULT_THEME_COLOR;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return SAFE_THEME_COLORS.contains(normalized)
                ? normalized
                : TenantSettings.DEFAULT_THEME_COLOR;
    }

    public record InlineLogo(
            byte[] content,
            String contentType,
            String externalUrl) {
        public InlineLogo(
                byte[] content,
                String contentType) {
            this(content, contentType, null);
        }

        public InlineLogo {
            content = content == null ? new byte[0] : content.clone();
            contentType = contentType == null
                    ? "application/octet-stream"
                    : contentType;
            externalUrl = externalUrl == null
                    ? null
                    : externalUrl.trim();
        }

        public static InlineLogo external(String externalUrl) {
            return new InlineLogo(
                    new byte[0],
                    "application/octet-stream",
                    externalUrl);
        }

        @Override
        public byte[] content() {
            return content.clone();
        }
    }
}
