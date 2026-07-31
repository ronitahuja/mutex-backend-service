package com.mutex.auth.service;

import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtServiceTest {

    private static final long ACCOUNT_EXPIRATION = Duration.ofDays(30).toMillis();
    private static final long LIMITED_EXPIRATION = Duration.ofDays(1).toMillis();
    private static final long CLOCK_TOLERANCE_MS = Duration.ofSeconds(2).toMillis();

    private final JwtService jwtService = new JwtService(
            "test-secret-that-is-long-enough-for-hmac-sha-256-signing",
            ACCOUNT_EXPIRATION,
            LIMITED_EXPIRATION,
            LIMITED_EXPIRATION);

    @Test
    void accountTokenUsesThirtyDayExpiration() {
        assertTenantTokenLifetime("RECRUITER", ACCOUNT_EXPIRATION);
        assertTenantTokenLifetime("TENANT_ADMIN", ACCOUNT_EXPIRATION);
        assertTokenLifetime("ADMIN", ACCOUNT_EXPIRATION);
    }

    @Test
    void limitedTokensRemainShortLived() {
        assertTokenLifetime("ONBOARDING", LIMITED_EXPIRATION);

        String token = jwtService.generateCandidateToken(
                "candidate@example.com",
                "project-1",
                "tenant-1",
                "access-1");
        Claims claims = jwtService.parseToken(token);
        long actualLifetime = claims.getExpiration().getTime()
                - claims.getIssuedAt().getTime();

        assertEquals("CANDIDATE", claims.get("role"));
        assertEquals("project-1", claims.get("projectId"));
        assertEquals("tenant-1", claims.get("tenantId"));
        assertEquals("access-1", claims.get("projectAccessId"));
        assertTrue(
                Math.abs(LIMITED_EXPIRATION - actualLifetime)
                        <= CLOCK_TOLERANCE_MS);
    }

    @Test
    void candidateCannotReceiveAnUnscopedGenericToken() {
        assertThrows(
                IllegalArgumentException.class,
                () -> jwtService.generateToken(
                        "candidate@example.com",
                        "candidate@example.com",
                        "CANDIDATE"));
    }

    @Test
    void unsupportedRoleCannotReceiveAnAccountToken() {
        assertThrows(
                IllegalArgumentException.class,
                () -> jwtService.generateToken("user-id", "user@example.com", "UNKNOWN"));
    }

    private void assertTokenLifetime(String role, long expectedLifetime) {
        String token = jwtService.generateToken("user-id", "user@example.com", role);
        Claims claims = jwtService.parseToken(token);
        Date issuedAt = claims.getIssuedAt();
        Date expiration = claims.getExpiration();
        long actualLifetime = expiration.getTime() - issuedAt.getTime();

        assertEquals(role, claims.get("role"));
        assertTrue(
                Math.abs(expectedLifetime - actualLifetime) <= CLOCK_TOLERANCE_MS,
                () -> "Unexpected token lifetime for " + role + ": " + actualLifetime);
    }

    private void assertTenantTokenLifetime(
            String role,
            long expectedLifetime) {
        String token = jwtService.generateTenantToken(
                "user-id",
                "user@example.com",
                role,
                "tenant-1");
        Claims claims = jwtService.parseToken(token);
        long actualLifetime = claims.getExpiration().getTime()
                - claims.getIssuedAt().getTime();

        assertEquals(role, claims.get("role"));
        assertEquals("tenant-1", claims.get("tenantId"));
        assertTrue(
                Math.abs(expectedLifetime - actualLifetime)
                        <= CLOCK_TOLERANCE_MS);
    }
}
