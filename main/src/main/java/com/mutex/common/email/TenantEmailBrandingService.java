package com.mutex.common.email;

import com.mutex.storage.R2StorageService;
import com.mutex.tenant.model.TenantSettings;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.Set;

@Service
@Slf4j
public class TenantEmailBrandingService {
    private static final int MAX_INLINE_LOGO_BYTES = 1_000_000;
    private static final Set<String> SAFE_INLINE_CONTENT_TYPES = Set.of(
            "image/png",
            "image/jpeg",
            "image/gif",
            "image/webp");

    private final R2StorageService r2StorageService;
    private final String publicApiBaseUrl;

    public TenantEmailBrandingService(
            R2StorageService r2StorageService,
            @Value("${app.public-api-base-url:http://localhost:8080}")
            String publicApiBaseUrl) {
        this.r2StorageService = r2StorageService;
        this.publicApiBaseUrl = requireHttpBaseUrl(publicApiBaseUrl);
    }

    public Mono<EmailBranding> resolve(TenantSettings settings) {
        EmailBranding baseBranding = new EmailBranding(
                settings == null ? null : settings.getCompanyName(),
                settings == null ? null : settings.getThemeColor(),
                null);
        if (settings == null || !safeLogoKey(settings.getCompanyLogoKey())) {
            return Mono.just(baseBranding);
        }
        EmailBranding fallbackBranding = baseBranding.withLogo(
                EmailBranding.InlineLogo.external(
                        publicLogoUrl(settings.getCompanyLogoKey())));
        if (!safeRasterLogoKey(settings.getCompanyLogoKey())) {
            return Mono.just(fallbackBranding);
        }

        return r2StorageService.openObject(
                        settings.getCompanyLogoKey(),
                        null)
                .flatMap(storedObject -> readInlineLogo(storedObject)
                        .map(baseBranding::withLogo))
                .defaultIfEmpty(fallbackBranding)
                .onErrorResume(error -> {
                    log.warn(
                            "Tenant email logo unavailable; sending branded mail without an inline logo: tenant={}",
                            settings.getId());
                    return Mono.just(fallbackBranding);
                });
    }

    private Mono<EmailBranding.InlineLogo> readInlineLogo(
            R2StorageService.StoredObject storedObject) {
        String contentType = normalizedContentType(
                storedObject.contentType());
        if (!SAFE_INLINE_CONTENT_TYPES.contains(contentType)
                || storedObject.contentLength() > MAX_INLINE_LOGO_BYTES) {
            closeQuietly(storedObject.stream());
            return Mono.empty();
        }
        return Mono.fromCallable(() -> {
            try (InputStream stream = storedObject.stream()) {
                byte[] content = stream.readNBytes(
                        MAX_INLINE_LOGO_BYTES + 1);
                if (content.length > MAX_INLINE_LOGO_BYTES) {
                    return null;
                }
                return new EmailBranding.InlineLogo(
                        content,
                        contentType);
            }
        });
    }

    private static boolean safeLogoKey(String key) {
        return key != null
                && key.matches(
                        "logos/[a-zA-Z0-9_-]+\\.(png|jpe?g|gif|webp|svg)");
    }

    private static boolean safeRasterLogoKey(String key) {
        return key != null
                && key.matches(
                        "logos/[a-zA-Z0-9_-]+\\.(png|jpe?g|gif|webp)");
    }

    private static String normalizedContentType(String value) {
        if (value == null) {
            return "";
        }
        int delimiter = value.indexOf(';');
        return (delimiter < 0 ? value : value.substring(0, delimiter))
                .trim()
                .toLowerCase(java.util.Locale.ROOT);
    }

    private static void closeQuietly(InputStream stream) {
        try {
            stream.close();
        } catch (IOException ignored) {
            // The logo is optional; a close failure must not block email.
        }
    }

    private String publicLogoUrl(String key) {
        return publicApiBaseUrl
                + "/api/public/logos/"
                + key.substring("logos/".length());
    }

    private static String requireHttpBaseUrl(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    "Public API base URL is required");
        }
        URI uri;
        try {
            uri = URI.create(value.trim().replaceAll("/+$", ""));
        } catch (IllegalArgumentException error) {
            throw new IllegalStateException(
                    "Public API base URL must be a valid HTTP(S) URL",
                    error);
        }
        if (!"http".equalsIgnoreCase(uri.getScheme())
                && !"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalStateException(
                    "Public API base URL must use HTTP or HTTPS");
        }
        if (uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getQuery() != null
                || uri.getFragment() != null) {
            throw new IllegalStateException(
                    "Public API base URL must contain only scheme, host, "
                            + "optional port, and path");
        }
        return uri.toString().replaceAll("/+$", "");
    }
}
