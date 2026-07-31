package com.mutex.auth.security;

import com.mutex.common.exception.ApiException;
import org.springframework.security.core.Authentication;

/**
 * Immutable invitation scope carried by an authenticated candidate JWT.
 *
 * Candidate identity is not only an email address: every token belongs to one
 * exact project invitation. Controllers and socket handlers must preserve that
 * boundary when resolving candidate sessions.
 */
public record CandidateRequestScope(
        String email,
        String tenantId,
        String projectId,
        String projectAccessId) {

    public static CandidateRequestScope require(
            Authentication authentication) {
        boolean candidate = authentication != null
                && authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_CANDIDATE".equals(
                        authority.getAuthority()));
        if (!candidate
                || !(authentication.getDetails()
                        instanceof CandidateRequestScope scope)) {
            throw ApiException.forbidden(
                    "Candidate invitation scope is required");
        }
        return scope;
    }

    public void requireProject(String requestedProjectId) {
        if (requestedProjectId == null
                || !projectId.equals(requestedProjectId)) {
            throw ApiException.forbidden(
                    "This token belongs to a different interview invitation");
        }
    }
}
