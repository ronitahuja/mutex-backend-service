package com.mutex.tenant.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class TenantFrontendUrlService {
    private final String tenantBaseUrlTemplate;

    public TenantFrontendUrlService(
            @Value("${app.tenancy.frontend-base-url-template}")
            String tenantBaseUrlTemplate) {
        if (tenantBaseUrlTemplate == null
                || !tenantBaseUrlTemplate.contains("{subdomain}")) {
            throw new IllegalStateException(
                    "Tenant frontend URL template must contain {subdomain}");
        }
        this.tenantBaseUrlTemplate =
                tenantBaseUrlTemplate.replaceAll("/+$", "");
    }

    public String url(String subdomain, String path) {
        String normalizedSubdomain =
                TenantBrandingPolicy.requireSubdomain(subdomain);
        String normalizedPath = path.startsWith("/") ? path : "/" + path;
        return tenantBaseUrlTemplate.replace(
                "{subdomain}",
                normalizedSubdomain) + normalizedPath;
    }
}
