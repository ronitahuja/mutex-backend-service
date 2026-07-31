package com.mutex.terminal.service;

import com.mutex.auth.service.JwtService;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.common.exception.ApiException;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.project.service.CandidateProjectReadinessService;
import com.mutex.project.service.ProjectService;
import com.mutex.project.service.ProjectSessionService;
import com.mutex.recruiter.repository.ProjectAccessRepository;
import com.mutex.tenant.service.TenantAccessService;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class ScreenStreamAuthorizationService {
    private final JwtService jwtService;
    private final ProjectService projectService;
    private final ProjectAccessRepository projectAccessRepository;
    private final ProjectSessionRepository projectSessionRepository;
    private final ProjectRepository projectRepository;
    private final CandidateProjectReadinessService candidateProjectReadinessService;
    private final RecruiterUserRepository recruiterUserRepository;
    private final TenantAccessService tenantAccessService;

    public Mono<Void> authorize(
            String projectId,
            String candidateEmail,
            String peerRole,
            String token
    ) {
        return authorize(
                projectId,
                candidateEmail,
                peerRole,
                token,
                null);
    }

    public Mono<Void> authorize(
            String projectId,
            String candidateEmail,
            String peerRole,
            String token,
            String requestTenantId
    ) {
        Claims claims;
        try {
            if (token == null || token.isBlank()) {
                return Mono.error(ApiException.unauthorized(
                        "Screen stream authentication is required"));
            }
            claims = jwtService.parseToken(token);
        } catch (Exception error) {
            return Mono.error(ApiException.unauthorized(
                    "Screen stream authentication is invalid"));
        }

        if ("sender".equals(peerRole)) {
            return authorizeCandidate(
                    projectId,
                    candidateEmail,
                    claims,
                    requestTenantId);
        }
        if ("receiver".equals(peerRole)) {
            return authorizeRecruiter(
                    projectId,
                    claims,
                    requestTenantId);
        }
        return Mono.error(ApiException.badRequest("Invalid screen stream role"));
    }

    private Mono<Void> authorizeCandidate(
            String projectId,
            String requestedEmail,
            Claims claims,
            String requestTenantId
    ) {
        String role = claims.get("role", String.class);
        String tokenEmail = normalizeEmail(claims.get("email", String.class));
        String tokenSubject = normalizeEmail(claims.getSubject());
        String tokenProjectId = claims.get("projectId", String.class);
        String projectAccessId = claims.get(
                "projectAccessId",
                String.class);
        String tenantId = claims.get("tenantId", String.class);
        String candidateEmail = normalizeEmail(requestedEmail);
        if (!"CANDIDATE".equals(role)
                || tokenEmail == null
                || !tokenEmail.equals(tokenSubject)
                || !tokenEmail.equals(candidateEmail)
                || !projectId.equals(tokenProjectId)
                || projectAccessId == null
                || projectAccessId.isBlank()
                || tenantId == null
                || tenantId.isBlank()
                || (requestTenantId != null
                        && !tenantId.equals(requestTenantId))) {
            return Mono.error(ApiException.forbidden(
                    "Candidate screen stream access denied"));
        }

        return tenantAccessService.requireActiveSettings(tenantId)
                .then(Mono.defer(() -> projectRepository.findByIdAndTenantId(
                                projectId,
                                tenantId)
                        .switchIfEmpty(Mono.error(ApiException.notFound(
                                "Challenge not found")))
                        .flatMap(candidateProjectReadinessService::requireReady)
                        .then(projectAccessRepository
                                .findByIdAndTenantId(
                                        projectAccessId,
                                        tenantId)
                                .switchIfEmpty(Mono.error(ApiException.forbidden(
                                        "Candidate screen stream access denied")))
                                .flatMap(access -> {
                                    boolean validAccess = access.getActive() == 1
                                            && projectId.equals(
                                                    access.getProjectId())
                                            && candidateEmail.equals(
                                                    normalizeEmail(
                                                            access.getCandidateEmail()))
                                            && access.isOtpVerified()
                                            && access.getStartedAt() != null;
                                    if (!validAccess) {
                                        return Mono.error(ApiException.forbidden(
                                                "Candidate screen stream access denied"));
                                    }
                                    return projectSessionRepository
                                            .findFirstByTenantIdAndProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
                                                    tenantId,
                                                    projectId,
                                                    candidateEmail,
                                                    access.getStartedAt(),
                                                    1)
                                            .filter(session ->
                                                    ProjectSessionService
                                                            .isCaptureAllowedAt(
                                                                    session,
                                                                    LocalDateTime.now()))
                                            .switchIfEmpty(Mono.error(ApiException.forbidden(
                                                    "Candidate screen stream access denied")))
                                            .then();
                                }))));
    }

    private Mono<Void> authorizeRecruiter(
            String projectId,
            Claims claims,
            String requestTenantId) {
        String role = claims.get("role", String.class);
        String recruiterId = claims.getSubject();
        String tokenTenantId = claims.get("tenantId", String.class);
        String tenantId = requestTenantId == null
                ? tokenTenantId
                : requestTenantId;
        if (!"RECRUITER".equals(role)
                || recruiterId == null
                || recruiterId.isBlank()
                || tokenTenantId == null
                || tokenTenantId.isBlank()
                || (requestTenantId != null
                        && !requestTenantId.equals(tokenTenantId))) {
            return Mono.error(ApiException.forbidden(
                    "Recruiter screen stream access denied"));
        }
        return recruiterUserRepository.findByIdAndTenantId(
                        recruiterId,
                        tenantId)
                .filter(recruiter -> recruiter.isEmailVerified()
                        && recruiter.getActive() == 1
                        && recruiter.getTenantId().equals(tokenTenantId)
                        && recruiter.getRole() != null
                        && "RECRUITER".equals(
                                recruiter.getRole().name()))
                .switchIfEmpty(Mono.error(ApiException.unauthorized(
                        "Active recruiter account required")))
                .flatMap(recruiter -> tenantAccessService
                        .requireActiveSettings(recruiter.getTenantId()))
                .then(Mono.defer(() -> projectService
                        .getProjectById(projectId, recruiterId)))
                .then();
    }

    private String normalizeEmail(String value) {
        if (value == null) return null;
        return value.trim().toLowerCase(Locale.ROOT);
    }
}
