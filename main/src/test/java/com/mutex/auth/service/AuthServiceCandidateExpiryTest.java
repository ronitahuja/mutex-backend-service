package com.mutex.auth.service;

import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.repository.TenantUserRepository;
import com.mutex.auth.model.RecruiterUser;
import com.mutex.auth.security.CandidateRequestScope;
import com.mutex.common.exception.ApiException;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.project.service.CandidateProjectReadinessService;
import com.mutex.recruiter.model.ProjectAccess;
import com.mutex.recruiter.repository.ProjectAccessRepository;
import com.mutex.tenant.service.TenantAccessService;
import com.mutex.tenant.model.TenantSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceCandidateExpiryTest {
    private static final String INVITATION_TOKEN =
            "abcdefghijklmnopqrstuvwxyzABCDEFGH123456789";

    @Mock
    private RecruiterUserRepository recruiterUserRepository;
    @Mock
    private TenantUserRepository tenantUserRepository;
    @Mock
    private TenantAccessService tenantAccessService;
    @Mock
    private ProjectAccessRepository projectAccessRepository;
    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private ProjectSessionRepository projectSessionRepository;
    @Mock
    private CandidateProjectReadinessService candidateProjectReadinessService;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private JwtService jwtService;
    @Mock
    private OtpService otpService;
    @Mock
    private InvitationTokenService invitationTokenService;

    @InjectMocks
    private AuthService authService;

    @Test
    void uniqueInvitationLinkSendsOtpToItsMappedEmail() {
        ProjectAccess access = activeAccess();
        Project project = activeProject();
        stubTokenLookup(access, project);
        when(otpService.sendOtp(
                eq("candidate@example.com"),
                eq("project-access:invitation-token-hash"),
                any(TenantSettings.class)))
                .thenReturn(Mono.empty());

        StepVerifier.create(authService.sendCandidateOtp(INVITATION_TOKEN))
                .assertNext(response -> assertEquals(true, response.requiresOtp()))
                .verifyComplete();

        verify(otpService).sendOtp(
                eq("candidate@example.com"),
                eq("project-access:invitation-token-hash"),
                any(TenantSettings.class));
    }

    @Test
    void invitationAvailabilityCheckDoesNotGenerateOrSendOtp() {
        ProjectAccess access = activeAccess();
        Project project = activeProject();
        stubTokenLookup(access, project);

        StepVerifier.create(authService.checkCandidateInvitation(INVITATION_TOKEN))
                .assertNext(response -> {
                    assertEquals(true, response.ready());
                    assertEquals("Acme", response.companyName());
                    assertEquals(
                            "logos/tenant-1.png",
                            response.companyLogoKey());
                    assertEquals("#2563EB", response.themeColor());
                })
                .verifyComplete();

        verify(otpService, never()).sendOtp(
                eq("candidate@example.com"),
                eq("project-access:invitation-token-hash"),
                any(TenantSettings.class));
    }

    @Test
    void unavailableProjectReturnsNormalPreflightReadinessResponse() {
        ProjectAccess access = activeAccess();
        Project project = activeProject();
        stubTokenLookup(access, project);
        when(candidateProjectReadinessService.requireReady(project))
                .thenReturn(Mono.error(new ApiException(
                        CandidateProjectReadinessService.ERROR_MESSAGE,
                        HttpStatus.CONFLICT,
                        CandidateProjectReadinessService.ERROR_CODE)));

        StepVerifier.create(authService.checkCandidateInvitation(INVITATION_TOKEN))
                .assertNext(response -> {
                    assertEquals(false, response.ready());
                    assertEquals(
                            CandidateProjectReadinessService.ERROR_MESSAGE,
                            response.message());
                    assertEquals("Acme", response.companyName());
                    assertEquals("#2563EB", response.themeColor());
                })
                .verifyComplete();

        verify(otpService, never()).sendOtp(
                eq("candidate@example.com"),
                eq("project-access:invitation-token-hash"),
                any(TenantSettings.class));
    }

    @Test
    void uniqueInvitationLinkVerificationReturnsMappedProject() {
        ProjectAccess access = activeAccess();
        Project project = activeProject();
        stubTokenLookup(access, project);
        when(otpService.verifyOtp(
                "candidate@example.com",
                "123456",
                "project-access:invitation-token-hash"))
                .thenReturn(Mono.just(true));
        when(projectAccessRepository.save(access)).thenReturn(Mono.just(access));
        when(jwtService.generateCandidateToken(
                "candidate@example.com",
                "project-1",
                "tenant-1",
                "access-1"))
                .thenReturn("candidate-jwt");

        StepVerifier.create(authService.loginCandidate(
                        INVITATION_TOKEN,
                        "123456"))
                .assertNext(response -> {
                    assertEquals("candidate-jwt", response.token());
                    assertEquals("candidate@example.com", response.email());
                    assertEquals("project-1", response.projectId());
                    assertEquals("tenant-1", response.tenantId());
                    assertEquals("Acme", response.companyName());
                    assertEquals(
                            "logos/tenant-1.png",
                            response.companyLogoKey());
                    assertEquals("#2563EB", response.themeColor());
                })
                .verifyComplete();
    }

    @Test
    void currentCandidateProfileUsesLiveTenantBranding() {
        when(tenantAccessService.requireActiveSettings("tenant-1"))
                .thenReturn(Mono.just(TenantSettings.builder()
                        .id("tenant-1")
                        .companyName("Acme")
                        .companyLogoKey("logos/tenant-1.png")
                        .themeColor("#E11D48")
                        .tenantActive(true)
                        .build()));

        StepVerifier.create(authService.getCurrentCandidate(
                        new CandidateRequestScope(
                                "candidate@example.com",
                                "tenant-1",
                                "project-1",
                                "access-1")))
                .assertNext(profile -> {
                    assertEquals(
                            "candidate@example.com",
                            profile.email());
                    assertEquals("tenant-1", profile.tenantId());
                    assertEquals("Acme", profile.companyName());
                    assertEquals(
                            "logos/tenant-1.png",
                            profile.companyLogoKey());
                    assertEquals("#E11D48", profile.themeColor());
                })
                .verifyComplete();
    }

    @Test
    void expiredInterviewIsRejectedBeforeOtpIsGeneratedOrSent() {
        stubExpiredInterview();

        StepVerifier.create(authService.sendCandidateOtp(INVITATION_TOKEN))
                .expectErrorSatisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertEquals(HttpStatus.GONE, exception.getStatus());
                    assertEquals("This interview link has expired.", exception.getMessage());
                })
                .verify();

        verify(otpService, never()).sendOtp(
                eq("candidate@example.com"),
                eq("project-access:invitation-token-hash"),
                any(TenantSettings.class));
    }

    @Test
    void existingInvitationIsRejectedBeforeOtpWhenProjectIndexIsUnavailable() {
        ProjectAccess access = activeAccess();
        Project project = activeProject();
        stubTokenLookup(access, project);
        when(candidateProjectReadinessService.requireReady(project))
                .thenReturn(Mono.error(new ApiException(
                        CandidateProjectReadinessService.ERROR_MESSAGE,
                        HttpStatus.CONFLICT,
                        CandidateProjectReadinessService.ERROR_CODE)));

        StepVerifier.create(authService.sendCandidateOtp(INVITATION_TOKEN))
                .expectErrorSatisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertEquals(HttpStatus.CONFLICT, exception.getStatus());
                    assertEquals(
                            CandidateProjectReadinessService.ERROR_CODE,
                            exception.getCode());
                })
                .verify();

        verify(otpService, never()).sendOtp(
                eq("candidate@example.com"),
                eq("project-access:invitation-token-hash"),
                any(TenantSettings.class));
    }

    @Test
    void expiredInterviewIsRejectedBeforeAnExistingOtpIsConsumed() {
        stubExpiredInterview();

        StepVerifier.create(authService.loginCandidate(
                        INVITATION_TOKEN,
                        "123456"))
                .expectErrorSatisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertEquals(HttpStatus.GONE, exception.getStatus());
                    assertEquals("This interview link has expired.", exception.getMessage());
                })
                .verify();

        verify(otpService, never()).verifyOtp(
                "candidate@example.com",
                "123456",
                "project-access:invitation-token-hash");
    }

    @Test
    void matchingActiveSessionUsesItsFixedFutureDeadlineForOtp() {
        ProjectAccess access = activeAccess();
        access.setStartedAt(LocalDateTime.now().minusMinutes(31));
        Project project = activeProject();
        ProjectSession session = ProjectSession.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .accessStartedAt(access.getStartedAt())
                .expiresAt(LocalDateTime.now().plusDays(7))
                .status("ACTIVE")
                .active(1)
                .build();
        stubTokenLookup(access, project);
        when(projectSessionRepository
                .findFirstByProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
                        "project-1",
                        "candidate@example.com",
                        access.getStartedAt(),
                        1))
                .thenReturn(Mono.just(session));
        when(otpService.sendOtp(
                eq("candidate@example.com"),
                eq("project-access:invitation-token-hash"),
                any(TenantSettings.class)))
                .thenReturn(Mono.empty());

        StepVerifier.create(authService.sendCandidateOtp(INVITATION_TOKEN))
                .expectNextCount(1)
                .verifyComplete();

        verify(otpService).sendOtp(
                eq("candidate@example.com"),
                eq("project-access:invitation-token-hash"),
                any(TenantSettings.class));
    }

    @Test
    void matchingSubmittedSessionCanReopenReadOnlyReviewBeforeDeadline() {
        ProjectAccess access = activeAccess();
        access.setStartedAt(LocalDateTime.now().minusMinutes(5));
        ProjectSession session = ProjectSession.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .accessStartedAt(access.getStartedAt())
                .expiresAt(LocalDateTime.now().plusDays(7))
                .status("SUBMITTED")
                .active(1)
                .build();
        stubTokenLookup(access, activeProject());
        when(projectSessionRepository
                .findFirstByProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
                        "project-1",
                        "candidate@example.com",
                        access.getStartedAt(),
                        1))
                .thenReturn(Mono.just(session));
        when(otpService.sendOtp(
                eq("candidate@example.com"),
                eq("project-access:invitation-token-hash"),
                any(TenantSettings.class)))
                .thenReturn(Mono.empty());

        StepVerifier.create(authService.sendCandidateOtp(INVITATION_TOKEN))
                .expectNextCount(1)
                .verifyComplete();

        verify(otpService).sendOtp(
                eq("candidate@example.com"),
                eq("project-access:invitation-token-hash"),
                any(TenantSettings.class));
    }

    @Test
    void completedSessionCannotReopenEvenBeforeItsFormerDeadline() {
        ProjectAccess access = activeAccess();
        access.setStartedAt(LocalDateTime.now().minusMinutes(5));
        ProjectSession session = ProjectSession.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .accessStartedAt(access.getStartedAt())
                .expiresAt(LocalDateTime.now().plusDays(7))
                .status("COMPLETED")
                .active(1)
                .build();
        stubTokenLookup(access, activeProject());
        when(projectSessionRepository
                .findFirstByProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
                        "project-1",
                        "candidate@example.com",
                        access.getStartedAt(),
                        1))
                .thenReturn(Mono.just(session));

        StepVerifier.create(authService.sendCandidateOtp(INVITATION_TOKEN))
                .expectErrorSatisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertEquals(HttpStatus.GONE, exception.getStatus());
                    assertEquals(
                            "This interview link has expired.",
                            exception.getMessage());
                })
                .verify();

        verify(otpService, never()).sendOtp(
                eq("candidate@example.com"),
                eq("project-access:invitation-token-hash"),
                any(TenantSettings.class));
    }

    @Test
    void inactiveTenantBlocksAnExistingInvitationBeforeOtp() {
        ProjectAccess access = activeAccess();
        Project project = activeProject();
        stubTokenLookup(access, project);
        when(tenantAccessService.requireActiveSettings("tenant-1"))
                .thenReturn(Mono.error(
                        TenantAccessService.inactiveTenant()));

        StepVerifier.create(authService.sendCandidateOtp(
                        INVITATION_TOKEN))
                .expectErrorSatisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertEquals(
                            HttpStatus.FORBIDDEN,
                            exception.getStatus());
                    assertEquals(
                            TenantAccessService.INACTIVE_CODE,
                            exception.getCode());
                })
                .verify();

        verify(otpService, never()).sendOtp(
                eq("candidate@example.com"),
                eq("project-access:invitation-token-hash"),
                any(TenantSettings.class));
    }

    private void stubExpiredInterview() {
        ProjectAccess access = activeAccess();
        access.setStartedAt(LocalDateTime.now().minusMinutes(31));
        stubTokenLookup(access, activeProject());
        when(projectSessionRepository
                .findFirstByProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
                        "project-1",
                        "candidate@example.com",
                        access.getStartedAt(),
                        1))
                .thenReturn(Mono.empty());
    }

    private void stubTokenLookup(ProjectAccess access, Project project) {
        when(invitationTokenService.isValidToken(INVITATION_TOKEN)).thenReturn(true);
        when(invitationTokenService.hashToken(INVITATION_TOKEN))
                .thenReturn("invitation-token-hash");
        when(projectAccessRepository.findByInvitationTokenHash("invitation-token-hash"))
                .thenReturn(Mono.just(access));
        when(projectRepository.findById("project-1")).thenReturn(Mono.just(project));
        lenient().when(recruiterUserRepository.findById("recruiter-1"))
                .thenReturn(Mono.just(RecruiterUser.builder()
                        .id("recruiter-1")
                        .tenantId("tenant-1")
                        .build()));
        lenient().when(tenantAccessService.requireActiveSettings(
                        "tenant-1"))
                .thenReturn(Mono.just(TenantSettings.builder()
                        .id("tenant-1")
                        .companyName("Acme")
                        .companyLogoKey("logos/tenant-1.png")
                        .themeColor("#2563EB")
                        .tenantActive(true)
                        .build()));
        lenient().when(candidateProjectReadinessService.requireReady(project))
                .thenReturn(Mono.just(project));
    }

    private ProjectAccess activeAccess() {
        return ProjectAccess.builder()
                .id("access-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .invitationTokenHash("invitation-token-hash")
                .build();
    }

    private Project activeProject() {
        return Project.builder()
                .id("project-1")
                .ownerId("recruiter-1")
                .status("ACTIVE")
                .estimatedMinutes(30)
                .build();
    }
}
