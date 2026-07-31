package com.mutex.auth.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

@Service
@Slf4j
public class JwtService {

    private final String secret;
    private final long accountExpiration;
    private final long candidateExpiration;
    private final long onboardingExpiration;

    public JwtService(
            @Value("${jwt.secret}") String secret,
            @Value("${jwt.account-expiration}") long accountExpiration,
            @Value("${jwt.candidate-expiration}") long candidateExpiration,
            @Value("${jwt.onboarding-expiration}") long onboardingExpiration) {
        this.secret = secret;
        this.accountExpiration = accountExpiration;
        this.candidateExpiration = candidateExpiration;
        this.onboardingExpiration = onboardingExpiration;
    }

    private SecretKey getKey() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    public String generateToken(String userId, String email, String role) {
        long expiration = switch (role) {
            case "ADMIN" -> accountExpiration;
            case "TENANT_ADMIN", "RECRUITER" ->
                    throw new IllegalArgumentException(
                            "Tenant account tokens require tenant scope");
            case "CANDIDATE" -> throw new IllegalArgumentException(
                    "Candidate tokens require project and tenant scope");
            case "ONBOARDING" -> onboardingExpiration;
            default -> throw new IllegalArgumentException("Unsupported JWT role");
        };

        return Jwts.builder()
                .subject(userId)
                .claim("email", email)
                .claim("role", role)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + expiration))
                .signWith(getKey())
                .compact();
    }

    public String generateTenantToken(
            String userId,
            String email,
            String role,
            String tenantId) {
        if (!"TENANT_ADMIN".equals(role) && !"RECRUITER".equals(role)) {
            throw new IllegalArgumentException(
                    "Only tenant accounts can receive tenant tokens");
        }
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("Tenant token scope is incomplete");
        }
        return Jwts.builder()
                .subject(userId)
                .claim("email", email)
                .claim("role", role)
                .claim("tenantId", tenantId)
                .issuedAt(new Date())
                .expiration(new Date(
                        System.currentTimeMillis() + accountExpiration))
                .signWith(getKey())
                .compact();
    }

    public String generateOnboardingToken(
            String userId,
            String email,
            String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException(
                    "Onboarding token scope is incomplete");
        }
        return Jwts.builder()
                .subject(userId)
                .claim("email", email)
                .claim("role", "ONBOARDING")
                .claim("tenantId", tenantId)
                .issuedAt(new Date())
                .expiration(new Date(
                        System.currentTimeMillis() + onboardingExpiration))
                .signWith(getKey())
                .compact();
    }

    public String generateCandidateToken(
            String email,
            String projectId,
            String tenantId,
            String projectAccessId) {
        if (email == null || email.isBlank()
                || projectId == null || projectId.isBlank()
                || tenantId == null || tenantId.isBlank()
                || projectAccessId == null || projectAccessId.isBlank()) {
            throw new IllegalArgumentException(
                    "Candidate token scope is incomplete");
        }

        return Jwts.builder()
                .subject(email)
                .claim("email", email)
                .claim("role", "CANDIDATE")
                .claim("projectId", projectId)
                .claim("tenantId", tenantId)
                .claim("projectAccessId", projectAccessId)
                .issuedAt(new Date())
                .expiration(new Date(
                        System.currentTimeMillis() + candidateExpiration))
                .signWith(getKey())
                .compact();
    }

    public Claims parseToken(String token) {
        return Jwts.parser()
                .verifyWith(getKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public boolean isValid(String token) {
        try {
            parseToken(token);
            return true;
        } catch (Exception e) {
            log.debug("Token validation failed: {}", e.getMessage());
            return false;
        }
    }

    public String getUserId(String token) {
        return parseToken(token).getSubject();
    }

    public String getEmail(String token) {
        return (String) parseToken(token).get("email");
    }

    public String getRole(String token) {
        return (String) parseToken(token).get("role");
    }

    public String getTenantId(String token) {
        return (String) parseToken(token).get("tenantId");
    }
}
