package com.mutex.auth.security;

import com.mutex.common.exception.ApiException;
import org.springframework.security.core.Authentication;

/**
 * Canonical tenant context resolved from the request host and attached by the
 * JWT filter. Client-provided tenant IDs are never accepted as authority.
 */
public record TenantRequestScope(String tenantId) {
    public TenantRequestScope {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId is required");
        }
    }

    public static String requireTenantId(Authentication authentication) {
        if (authentication != null
                && authentication.getDetails()
                instanceof TenantRequestScope scope) {
            return scope.tenantId();
        }
        if (authentication != null
                && authentication.getDetails()
                instanceof CandidateRequestScope scope) {
            return scope.tenantId();
        }
        throw ApiException.forbidden("Tenant request scope is unavailable");
    }
}
