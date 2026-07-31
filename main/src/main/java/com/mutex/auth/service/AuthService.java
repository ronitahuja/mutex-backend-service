package com.mutex.auth.service;

import com.mutex.auth.dto.*;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.repository.TenantUserRepository;
import com.mutex.auth.security.CandidateRequestScope;
import com.mutex.common.exception.ApiException;
import com.mutex.project.service.CandidateProjectReadinessService;
import com.mutex.tenant.model.TenantSettings;
import com.mutex.tenant.service.TenantAccessService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.Locale;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthService {
    private final RecruiterUserRepository recruiterUserRepository;
    private final TenantUserRepository tenantUserRepository;
    private final TenantAccessService tenantAccessService;
    private final com.mutex.recruiter.repository.ProjectAccessRepository projectAccessRepository;
    private final com.mutex.project.repository.ProjectRepository projectRepository;
    private final com.mutex.project.repository.ProjectSessionRepository projectSessionRepository;
    private final CandidateProjectReadinessService candidateProjectReadinessService;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final OtpService otpService;
    private final InvitationTokenService invitationTokenService;

    /**
     * Kept for service-level callers that already resolved the account from
     * the repository. HTTP controllers must use the tenant-scoped overload.
     */
    public Mono<LoginResponse> loginTenantAdmin(LoginRequest request) {
        return tenantUserRepository.findByEmail(request.email())
                .switchIfEmpty(Mono.error(ApiException.unauthorized(
                        "Invalid email or password")))
                .flatMap(user -> authenticateTenantAdmin(request, user));
    }

    public Mono<LoginResponse> loginTenantAdmin(
            LoginRequest request,
            String requestTenantId) {
        return tenantUserRepository.findByEmailAndTenantId(
                        request.email(),
                        requestTenantId)
                .switchIfEmpty(Mono.error(ApiException.unauthorized("Invalid email or password")))
                .flatMap(user -> authenticateTenantAdmin(request, user));
    }

    private Mono<LoginResponse> authenticateTenantAdmin(
            LoginRequest request,
            com.mutex.auth.model.TenantUser user) {
                    if (user.getActive() != 1) {
                        return Mono.error(ApiException.unauthorized(
                                "Invalid email or password"));
                    }
                    if (!user.isEmailVerified()
                            || user.getPasswordHash() == null
                            || user.getPasswordHash().isBlank()) {
                        return Mono.error(ApiException.unauthorized(
                                "Complete account onboarding first"));
                    }
                    if (!passwordEncoder.matches(
                            request.password(),
                            user.getPasswordHash())) {
                        return Mono.error(ApiException.unauthorized(
                                "Invalid email or password"));
                    }
                    String token = jwtService.generateTenantToken(
                            user.getId(),
                            user.getEmail(),
                            user.getRole().name(),
                            user.getTenantId());
                    return tenantAccessService
                            .activateOnFirstTenantAdminLogin(
                                    user.getTenantId())
                            .map(settings -> new LoginResponse(
                                    token,
                                    user.getId(),
                                    user.getEmail(),
                                    user.getName(),
                                    user.getRole().name(),
                                    user.isEmailVerified(),
                                    user.isPhoneVerified(),
                                    settings.getCompanyName(),
                                    settings.getCompanyLogoKey(),
                                    settings.getThemeColor(),
                                    user.getTenantId()));
    }

    public Mono<LoginResponse> loginRecruiter(
            LoginRequest request,
            String requestTenantId) {
        return recruiterUserRepository.findByCompanyEmailAndTenantId(
                        request.email(),
                        requestTenantId)
                .switchIfEmpty(Mono.error(ApiException.unauthorized("Invalid email or password")))
                .flatMap(user -> authenticateRecruiter(request, user));
    }

    private Mono<LoginResponse> authenticateRecruiter(
            LoginRequest request,
            com.mutex.auth.model.RecruiterUser user) {
                    if (user.getActive() != 1) {
                        return Mono.error(ApiException.unauthorized(
                                "Invalid email or password"));
                    }
                    if (!user.isEmailVerified()
                            || user.getPasswordHash() == null
                            || user.getPasswordHash().isBlank()) {
                        return Mono.error(ApiException.unauthorized(
                                "Complete account onboarding first"));
                    }
                    if (!passwordEncoder.matches(
                            request.password(),
                            user.getPasswordHash())) {
                        return Mono.error(ApiException.unauthorized(
                                "Invalid email or password"));
                    }
                    String token = jwtService.generateTenantToken(
                            user.getId(),
                            user.getCompanyEmail(),
                            user.getRole().name(),
                            user.getTenantId());
                    return requireRecruiterTenantSettings(user)
                            .map(settings -> new LoginResponse(
                                    token,
                                    user.getId(),
                                    user.getCompanyEmail(),
                                    user.getName(),
                                    user.getRole().name(),
                                    user.isEmailVerified(),
                                    user.isPhoneVerified(),
                                    settings.getCompanyName(),
                                    settings.getCompanyLogoKey(),
                                    settings.getThemeColor(),
                                    user.getTenantId()));
    }

    public Mono<LoginResponse> loginRecruiter(LoginRequest request) {
        return recruiterUserRepository.findByCompanyEmail(request.email())
                .switchIfEmpty(Mono.error(ApiException.unauthorized(
                        "Invalid email or password")))
                .flatMap(user -> authenticateRecruiter(request, user));
    }

    public Mono<AuthResponse> sendCandidateOtp(String invitationToken) {
        return sendCandidateOtp(invitationToken, null);
    }

    public Mono<CandidateInvitationAvailability> checkCandidateInvitation(
            String invitationToken) {
        return checkCandidateInvitation(invitationToken, null);
    }

    public Mono<CandidateLoginResponse> loginCandidate(
            String invitationToken,
            String otp) {
        return loginCandidate(invitationToken, otp, null);
    }

    public Mono<AuthResponse> sendCandidateOtp(
            String invitationToken,
            String requestTenantId) {
        return requireUsableInterviewAccess(invitationToken, requestTenantId)
                .flatMap(context -> otpService.sendOtp(
                        normalizeEmail(
                                context.access().getCandidateEmail()),
                        otpPurpose(context.access()),
                        context.tenantSettings()))
                .thenReturn(new AuthResponse("OTP sent successfully.", true));
    }

    public Mono<CandidateInvitationAvailability> checkCandidateInvitation(
            String invitationToken,
            String requestTenantId) {
        return requireInterviewAccess(invitationToken, requestTenantId)
                .flatMap(context -> candidateProjectReadinessService
                        .requireReady(context.project())
                        .thenReturn(candidateInvitationAvailability(
                                context.tenantSettings(),
                                true,
                                "Invitation is ready."))
                        .onErrorResume(ApiException.class, error ->
                                CandidateProjectReadinessService.ERROR_CODE.equals(
                                        error.getCode())
                                        ? Mono.just(candidateInvitationAvailability(
                                                context.tenantSettings(),
                                                false,
                                                CandidateProjectReadinessService
                                                        .ERROR_MESSAGE))
                                        : Mono.error(error)));
    }

    public Mono<CandidateLoginResponse> loginCandidate(
            String invitationToken,
            String otp,
            String requestTenantId) {
        return requireUsableInterviewAccess(invitationToken, requestTenantId)
                .flatMap(context -> {
                    com.mutex.recruiter.model.ProjectAccess access =
                            context.access();
                    String normalizedEmail = normalizeEmail(access.getCandidateEmail());
                    return otpService.verifyOtp(normalizedEmail, otp, otpPurpose(access))
                            .flatMap(valid -> {
                                if (!valid) {
                                    return Mono.error(ApiException.badRequest(
                                            "Invalid or expired OTP"));
                                }
                                if (access.getStartedAt() == null) {
                                    access.setStartedAt(LocalDateTime.now());
                                }
                                access.setOtpVerified(true);
                                access.setLastAccessedAt(LocalDateTime.now());
                                return projectAccessRepository.save(access)
                                        .map(savedAccess -> {
                                            String token =
                                                    jwtService.generateCandidateToken(
                                                    normalizedEmail,
                                                    savedAccess.getProjectId(),
                                                    context.tenantSettings()
                                                            .getId(),
                                                    savedAccess.getId());
                                            return new CandidateLoginResponse(
                                                    token,
                                                    normalizedEmail,
                                                    normalizedEmail,
                                                    normalizedEmail,
                                                    "CANDIDATE",
                                                    true,
                                                    savedAccess.getProjectId(),
                                                    context.tenantSettings()
                                                            .getCompanyName(),
                                                    context.tenantSettings()
                                                            .getCompanyLogoKey(),
                                                    context.tenantSettings()
                                                            .getThemeColor(),
                                                    context.tenantSettings()
                                                            .getId());
                                        });
                            });
                });
    }

    private Mono<CandidateInterviewAccess> requireUsableInterviewAccess(
            String invitationToken,
            String requestTenantId) {
        return requireInterviewAccess(invitationToken, requestTenantId)
                .flatMap(context -> candidateProjectReadinessService
                        .requireReady(context.project())
                        .thenReturn(context));
    }

    private Mono<CandidateInterviewAccess> requireInterviewAccess(
            String invitationToken,
            String requestTenantId) {
        if (!invitationTokenService.isValidToken(invitationToken)) {
            return Mono.error(ApiException.gone(
                    "This interview link is invalid or has expired."));
        }
        String invitationTokenHash = invitationTokenService.hashToken(invitationToken);
        Mono<com.mutex.recruiter.model.ProjectAccess> accessLookup =
                requestTenantId == null
                        ? projectAccessRepository.findByInvitationTokenHash(
                                invitationTokenHash)
                        : projectAccessRepository
                                .findByInvitationTokenHashAndTenantId(
                                        invitationTokenHash,
                                        requestTenantId);
        return accessLookup
                .switchIfEmpty(Mono.error(
                        ApiException.gone("This interview link is invalid or has expired.")))
                .flatMap(access -> {
                    if (access.getActive() != 1) {
                        return Mono.error(ApiException.gone(
                                "This interview link is invalid or has expired."));
                    }
                    Mono<com.mutex.project.model.Project> projectLookup =
                            requestTenantId == null
                                    ? projectRepository.findById(
                                            access.getProjectId())
                                    : projectRepository.findByIdAndTenantId(
                                            access.getProjectId(),
                                            requestTenantId);
                    return projectLookup
                            .switchIfEmpty(Mono.error(
                                    ApiException.gone("This interview link has expired.")))
                            .flatMap(project -> {
                                if (!"ACTIVE".equals(project.getStatus())) {
                                    return Mono.error(ApiException.gone(
                                            "This interview link has expired."));
                                }
                                if (project.getEstimatedMinutes() <= 0) {
                                    return Mono.error(ApiException.gone(
                                            "This interview link has expired."));
                                }
                                return requireActiveProjectTenant(project)
                                        .flatMap(tenantSettings ->
                                                requireUnexpiredInterviewDeadline(
                                                        access,
                                                        project)
                                                        .map(usableAccess ->
                                                                requireRequestTenant(
                                                                        new CandidateInterviewAccess(
                                                                        usableAccess,
                                                                        project,
                                                                        tenantSettings),
                                                                        requestTenantId)));
                            });
                });
    }

    private CandidateInterviewAccess requireRequestTenant(
            CandidateInterviewAccess context,
            String requestTenantId) {
        if (requestTenantId != null
                && !requestTenantId.equals(context.tenantSettings().getId())) {
            throw ApiException.gone(
                    "This interview link is invalid for this organization.");
        }
        return context;
    }

    private Mono<TenantSettings> requireActiveProjectTenant(
            com.mutex.project.model.Project project) {
        if (project.getOwnerId() == null
                || project.getOwnerId().isBlank()) {
            return Mono.error(ApiException.forbidden(
                    "This interview is unavailable. Please contact the recruiter."));
        }
        Mono<com.mutex.auth.model.RecruiterUser> recruiterLookup =
                project.getTenantId() == null
                        || project.getTenantId().isBlank()
                        ? recruiterUserRepository.findById(
                                project.getOwnerId())
                        : recruiterUserRepository.findByIdAndTenantId(
                                project.getOwnerId(),
                                project.getTenantId());
        return recruiterLookup
                .switchIfEmpty(Mono.error(ApiException.forbidden(
                        "This interview is unavailable. Please contact the recruiter.")))
                .flatMap(recruiter -> tenantAccessService
                        .requireActiveSettings(recruiter.getTenantId()));
    }

    private Mono<com.mutex.recruiter.model.ProjectAccess> requireUnexpiredInterviewDeadline(
            com.mutex.recruiter.model.ProjectAccess access,
            com.mutex.project.model.Project project) {
        if (access.getStartedAt() == null) {
            return Mono.just(access);
        }

        Mono<com.mutex.project.model.ProjectSession> sessionLookup =
                access.getTenantId() == null
                        || access.getTenantId().isBlank()
                        ? projectSessionRepository
                                .findFirstByProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
                                        access.getProjectId(),
                                        normalizeEmail(access.getCandidateEmail()),
                                        access.getStartedAt(),
                                        1)
                        : projectSessionRepository
                                .findFirstByTenantIdAndProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
                                        access.getTenantId(),
                                        access.getProjectId(),
                                        normalizeEmail(access.getCandidateEmail()),
                                        access.getStartedAt(),
                                        1);
        return sessionLookup
                .filter(session -> session.getExpiresAt() != null)
                .flatMap(session -> {
                    boolean canEnterWorkspace =
                            ("ACTIVE".equalsIgnoreCase(session.getStatus())
                                    || "SUBMITTED".equalsIgnoreCase(
                                            session.getStatus()))
                                    && session.getExpiresAt()
                                            .isAfter(LocalDateTime.now());
                    if (canEnterWorkspace) {
                        return Mono.just(access);
                    }
                    return Mono.error(ApiException.gone(
                            "This interview link has expired."));
                })
                .switchIfEmpty(Mono.defer(() -> access.getStartedAt()
                        .plusMinutes(project.getEstimatedMinutes())
                        .isAfter(LocalDateTime.now())
                        ? Mono.just(access)
                        : Mono.error(ApiException.gone(
                                "This interview link has expired."))));
    }

    private static String otpPurpose(com.mutex.recruiter.model.ProjectAccess access) {
        return "project-access:" + access.getInvitationTokenHash();
    }

    private record CandidateInterviewAccess(
            com.mutex.recruiter.model.ProjectAccess access,
            com.mutex.project.model.Project project,
            TenantSettings tenantSettings) {
    }

    private static CandidateInvitationAvailability candidateInvitationAvailability(
            TenantSettings settings,
            boolean ready,
            String message) {
        return new CandidateInvitationAvailability(
                ready,
                message,
                settings.getCompanyName(),
                settings.getCompanyLogoKey(),
                settings.getThemeColor());
    }

    public Mono<UserProfile> getCurrentUser(String userId, String role) {
        return getCurrentUser(userId, role, null);
    }

    public Mono<UserProfile> getCurrentUser(
            String userId,
            String role,
            String tenantId) {
        if ("CANDIDATE".equals(role)) {
            return Mono.error(ApiException.forbidden(
                    "Candidate invitation scope is required"));
        }
        if ("RECRUITER".equals(role)) {
            Mono<com.mutex.auth.model.RecruiterUser> lookup =
                    tenantId == null
                            ? recruiterUserRepository.findById(userId)
                            : recruiterUserRepository.findByIdAndTenantId(
                                    userId,
                                    tenantId);
            return lookup
                    .switchIfEmpty(Mono.error(ApiException.notFound("User not found")))
                    .flatMap(this::recruiterProfile);
        }
        return Mono.error(ApiException.forbidden("Profile is not available for this role"));
    }

    public Mono<CandidateProfileResponse> getCurrentCandidate(
            CandidateRequestScope scope) {
        return tenantAccessService.requireActiveSettings(scope.tenantId())
                .map(settings -> new CandidateProfileResponse(
                        scope.email(),
                        scope.email(),
                        scope.email(),
                        "CANDIDATE",
                        true,
                        settings.getId(),
                        settings.getCompanyName(),
                        settings.getCompanyLogoKey(),
                        settings.getThemeColor()));
    }

    public Mono<UserProfile> updateCurrentUser(String userId, String role, String name) {
        return updateCurrentUser(userId, role, name, null);
    }

    public Mono<UserProfile> updateCurrentUser(
            String userId,
            String role,
            String name,
            String tenantId) {
        if ("RECRUITER".equals(role)) {
            Mono<com.mutex.auth.model.RecruiterUser> lookup =
                    tenantId == null
                            ? recruiterUserRepository.findById(userId)
                            : recruiterUserRepository.findByIdAndTenantId(
                                    userId,
                                    tenantId);
            return lookup
                    .switchIfEmpty(Mono.error(ApiException.notFound("User not found")))
                    .flatMap(user -> {
                        user.setName(name);
                        user.setUpdatedAt(LocalDateTime.now());
                        return recruiterUserRepository.save(user);
                    })
                    .flatMap(this::recruiterProfile);
        }
        return Mono.error(ApiException.forbidden("Profile updates are not available for this role"));
    }

    private Mono<TenantSettings> requireRecruiterTenantSettings(
            com.mutex.auth.model.RecruiterUser recruiter) {
        if (recruiter.getTenantId() == null
                || recruiter.getTenantId().isBlank()) {
            return Mono.error(ApiException.forbidden(
                    "Recruiter is not assigned to a tenant"));
        }
        return tenantUserRepository
                .existsByTenantIdAndActive(recruiter.getTenantId(), 1)
                .flatMap(activeTenant -> activeTenant
                        ? tenantAccessService.requireActiveSettings(
                                recruiter.getTenantId())
                        : Mono.error(ApiException.forbidden(
                                "Recruiter tenant is unavailable")));
    }

    private Mono<RecruiterProfileResponse> recruiterProfile(
            com.mutex.auth.model.RecruiterUser recruiter) {
        return requireRecruiterTenantSettings(recruiter)
                .map(settings -> new RecruiterProfileResponse(
                        recruiter.getId(),
                        recruiter.getCompanyEmail(),
                        recruiter.getName(),
                        settings.getCompanyName(),
                        settings.getCompanyLogoKey(),
                        settings.getThemeColor(),
                        recruiter.getCompanyWebsite(),
                        recruiter.getRole().name(),
                        recruiter.isEmailVerified(),
                        recruiter.isPhoneVerified()));
    }

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
