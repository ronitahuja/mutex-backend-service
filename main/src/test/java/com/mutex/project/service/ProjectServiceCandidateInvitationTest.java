package com.mutex.project.service;

import com.mutex.ai.service.CodeIndexingService;
import com.mutex.ai.service.mcp.McpService;
import com.mutex.auth.service.InvitationTokenService;
import com.mutex.auth.service.OtpService;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.model.RecruiterUser;
import com.mutex.common.exception.ApiException;
import com.mutex.common.util.EncryptionUtil;
import com.mutex.project.model.Project;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.recruiter.dto.ShareProjectRequest;
import com.mutex.recruiter.model.InvitationDeliveryStatus;
import com.mutex.recruiter.model.ProjectAccess;
import com.mutex.recruiter.model.ScreenRecording;
import com.mutex.recruiter.repository.ProjectAccessRepository;
import com.mutex.recruiter.repository.ScreenRecordingRepository;
import com.mutex.tenant.model.TenantSettings;
import com.mutex.tenant.repository.TenantSettingsRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProjectServiceCandidateInvitationTest {
    private static final String INVITATION_TOKEN =
            "abcdefghijklmnopqrstuvwxyzABCDEFGH123456789";

    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private ProjectAccessRepository projectAccessRepository;
    @Mock
    private ScreenRecordingRepository screenRecordingRepository;
    @Mock
    private OtpService otpService;
    @Mock
    private InvitationTokenService invitationTokenService;
    @Mock
    private EncryptionUtil encryptionUtil;
    @Mock
    private McpService mcpService;
    @Mock
    private ProjectEnvironmentService projectEnvironmentService;
    @Mock
    private CodeIndexingService codeIndexingService;
    @Mock
    private RecruiterUserRepository recruiterUserRepository;
    @Mock
    private TenantSettingsRepository tenantSettingsRepository;
    private ProjectService projectService;
    private Project project;

    @BeforeEach
    void setUp() {
        projectService = new ProjectService(
                projectRepository,
                projectAccessRepository,
                screenRecordingRepository,
                otpService,
                invitationTokenService,
                encryptionUtil,
                mcpService,
                projectEnvironmentService,
                codeIndexingService,
                recruiterUserRepository,
                tenantSettingsRepository);
        project = Project.builder()
                .id("project-1")
                .tenantId("tenant-1")
                .ownerId("recruiter-1")
                .name("Backend challenge")
                .indexingStatus("COMPLETED")
                .indexedChunkCount(3)
                .build();

        when(projectRepository.findByIdAndTenantIdAndOwnerId(
                "project-1",
                "tenant-1",
                "recruiter-1"))
                .thenReturn(Mono.just(project));
        org.mockito.Mockito.lenient()
                .when(codeIndexingService.requireReadyIndex(project))
                .thenReturn(Mono.empty());
        org.mockito.Mockito.lenient()
                .when(projectRepository.save(project))
                .thenReturn(Mono.just(project));
        org.mockito.Mockito.lenient()
                .when(invitationTokenService.generateToken())
                .thenReturn(INVITATION_TOKEN);
        org.mockito.Mockito.lenient()
                .when(invitationTokenService.hashToken(INVITATION_TOKEN))
                .thenReturn("invitation-token-hash");
        org.mockito.Mockito.lenient()
                .when(recruiterUserRepository.findById("recruiter-1"))
                .thenReturn(Mono.just(RecruiterUser.builder()
                        .id("recruiter-1")
                        .tenantId("tenant-1")
                        .build()));
        org.mockito.Mockito.lenient()
                .when(recruiterUserRepository.findByIdAndTenantId(
                        "recruiter-1",
                        "tenant-1"))
                .thenReturn(Mono.just(RecruiterUser.builder()
                        .id("recruiter-1")
                        .tenantId("tenant-1")
                        .build()));
        org.mockito.Mockito.lenient()
                .when(tenantSettingsRepository.findById("tenant-1"))
                .thenReturn(Mono.just(TenantSettings.builder()
                        .id("tenant-1")
                        .subdomain("tenant")
                        .build()));
    }

    @Test
    void projectWithoutUsableIndexCannotInviteCandidates() {
        when(codeIndexingService.requireReadyIndex(project))
                .thenReturn(Mono.error(ApiException.badRequest(
                        "A usable code index is required before candidates can be invited.")));

        StepVerifier.create(projectService.shareProject(
                        "project-1",
                        new ShareProjectRequest(List.of("candidate@example.com"), null),
                        "recruiter-1"))
                .expectErrorMatches(error ->
                        error instanceof ApiException apiException
                                && apiException.getStatus() == HttpStatus.BAD_REQUEST
                                && error.getMessage().contains("usable code index"))
                .verify();

        verify(projectAccessRepository, never())
                .findAllByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        any(),
                        any(),
                        any(),
                        anyInt());
        verify(otpService, never()).sendProjectInvitation(
                any(), any(), any(), any());
    }

    @Test
    void createsOneNormalizedInvitationAndMarksItDelivered() {
        stubAccessSave();
        when(projectAccessRepository
                .findAllByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "tenant-1",
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.empty());
        when(otpService.sendProjectInvitation(
                eq("candidate@example.com"),
                eq(INVITATION_TOKEN),
                eq("Backend challenge"),
                any(TenantSettings.class)))
                .thenReturn(Mono.empty());

        StepVerifier.create(projectService.shareProject(
                        "project-1",
                        new ShareProjectRequest(
                                List.of("Candidate@Example.com", "candidate@example.com"),
                                null),
                        "recruiter-1"))
                .assertNext(access -> {
                    assertEquals("candidate@example.com", access.getCandidateEmail());
                    assertEquals(InvitationDeliveryStatus.INVITED, access.getInvitationStatus());
                    assertNotNull(access.getInvitationLastAttemptedAt());
                    assertNotNull(access.getInvitationSentAt());
                    assertEquals("invitation-token-hash", access.getInvitationTokenHash());
                })
                .verifyComplete();

        verify(otpService, times(1)).sendProjectInvitation(
                eq("candidate@example.com"),
                eq(INVITATION_TOKEN),
                eq("Backend challenge"),
                any(TenantSettings.class));
    }

    @Test
    void archivedProjectCannotInviteBeforePreparedImageIsReady() {
        project.setProjectArchiveKey("projects/project-1.zip");
        project.setImageStatus("FAILED");

        StepVerifier.create(projectService.shareProject(
                        "project-1",
                        new ShareProjectRequest(List.of("candidate@example.com"), null),
                        "recruiter-1"))
                .expectErrorMatches(error ->
                        error instanceof ApiException
                                && ((ApiException) error).getStatus() == HttpStatus.BAD_REQUEST
                                && error.getMessage().contains("runtime is not ready"))
                .verify();

        verify(projectAccessRepository, never())
                .findAllByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        any(),
                        any(),
                        any(),
                        anyInt());
        verify(otpService, never()).sendProjectInvitation(
                any(), any(), any(), any());
    }

    @Test
    void archivedProjectCannotInviteWithoutPublishedImageMapping() {
        project.setProjectArchiveKey("projects/project-1.zip");
        project.setImageStatus("READY");
        project.setCurrentImageId(null);

        StepVerifier.create(projectService.shareProject(
                        "project-1",
                        new ShareProjectRequest(
                                List.of("candidate@example.com"),
                                null),
                        "recruiter-1"))
                .expectErrorMatches(error ->
                        error instanceof ApiException apiException
                                && apiException.getStatus()
                                == HttpStatus.BAD_REQUEST
                                && error.getMessage().contains(
                                        "runtime is not ready"))
                .verify();

        verify(projectAccessRepository, never())
                .findAllByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        any(),
                        any(),
                        any(),
                        anyInt());
        verify(otpService, never())
                .sendProjectInvitation(any(), any(), any(), any());
    }

    @Test
    void duplicateInviteRejectsJoinedOrCompletedCandidate() {
        LocalDateTime joinedAt = LocalDateTime.now().minusMinutes(20);
        ProjectAccess joined = ProjectAccess.builder()
                .id("access-1")
                .tenantId("tenant-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(joinedAt)
                .invitationStatus(InvitationDeliveryStatus.INVITED)
                .invitationSentAt(joinedAt.minusMinutes(10))
                .build();
        when(projectAccessRepository
                .findAllByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "tenant-1",
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.just(joined));

        StepVerifier.create(projectService.shareProject(
                        "project-1",
                        new ShareProjectRequest(List.of("candidate@example.com"), null),
                        "recruiter-1"))
                .expectErrorMatches(error ->
                        error instanceof ApiException apiException
                                && apiException.getStatus() == HttpStatus.CONFLICT
                                && error.getMessage().contains(
                                        "already started or completed"))
                .verify();

        assertEquals(joinedAt, joined.getStartedAt());
        assertEquals(true, joined.isOtpVerified());
        verify(otpService, never()).sendProjectInvitation(
                any(), any(), any(), any());
        verify(projectAccessRepository, never()).save(joined);
    }

    @Test
    void upgradesLegacyInvitationToUniqueSecureLink() {
        stubAccessSave();
        ProjectAccess legacy = ProjectAccess.builder()
                .id("legacy-access")
                .tenantId("tenant-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .invitationStatus(InvitationDeliveryStatus.INVITED)
                .grantedAt(LocalDateTime.now().minusDays(1))
                .invitationSentAt(LocalDateTime.now().minusDays(1))
                .build();
        when(projectAccessRepository
                .findAllByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "tenant-1",
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.just(legacy));
        when(otpService.sendProjectInvitation(
                eq("candidate@example.com"),
                eq(INVITATION_TOKEN),
                eq("Backend challenge"),
                any(TenantSettings.class)))
                .thenReturn(Mono.empty());

        StepVerifier.create(projectService.shareProject(
                        "project-1",
                        new ShareProjectRequest(List.of("candidate@example.com"), null),
                        "recruiter-1"))
                .assertNext(access -> {
                    assertEquals(InvitationDeliveryStatus.INVITED, access.getInvitationStatus());
                    assertEquals("invitation-token-hash", access.getInvitationTokenHash());
                    assertNotNull(access.getInvitationSentAt());
                })
                .verifyComplete();

        verify(otpService).sendProjectInvitation(
                eq("candidate@example.com"),
                eq(INVITATION_TOKEN),
                eq("Backend challenge"),
                any(TenantSettings.class));
    }

    @Test
    void retriesAPreviouslyFailedDelivery() {
        stubAccessSave();
        ProjectAccess failed = ProjectAccess.builder()
                .id("access-2")
                .tenantId("tenant-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .invitationStatus(InvitationDeliveryStatus.DELIVERY_FAILED)
                .grantedAt(LocalDateTime.now().minusMinutes(5))
                .build();
        when(projectAccessRepository
                .findAllByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "tenant-1",
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.just(failed));
        when(otpService.sendProjectInvitation(
                eq("candidate@example.com"),
                eq(INVITATION_TOKEN),
                eq("Backend challenge"),
                any(TenantSettings.class)))
                .thenReturn(Mono.empty());

        StepVerifier.create(projectService.shareProject(
                        "project-1",
                        new ShareProjectRequest(List.of("candidate@example.com"), null),
                        "recruiter-1"))
                .assertNext(access -> {
                    assertEquals(InvitationDeliveryStatus.INVITED, access.getInvitationStatus());
                    assertNotNull(access.getInvitationSentAt());
                })
                .verifyComplete();
    }

    @Test
    void persistsDeliveryFailureAndReturnsDependencyError() {
        stubAccessSave();
        when(projectAccessRepository
                .findAllByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "tenant-1",
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.empty());
        when(otpService.sendProjectInvitation(
                eq("candidate@example.com"),
                eq(INVITATION_TOKEN),
                eq("Backend challenge"),
                any(TenantSettings.class)))
                .thenReturn(Mono.error(new IllegalStateException("mail unavailable")));

        StepVerifier.create(projectService.shareProject(
                        "project-1",
                        new ShareProjectRequest(List.of("candidate@example.com"), null),
                        "recruiter-1"))
                .expectErrorMatches(error -> error instanceof ApiException apiException
                        && apiException.getStatus() == HttpStatus.BAD_GATEWAY)
                .verify();

        verify(projectAccessRepository, times(3)).save(any(ProjectAccess.class));
    }

    @Test
    void candidateListHidesLegacyDuplicateActiveAccessRows() {
        ProjectAccess latest = ProjectAccess.builder()
                .id("access-latest")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .grantedAt(LocalDateTime.now())
                .build();
        ProjectAccess duplicate = ProjectAccess.builder()
                .id("access-older")
                .projectId("project-1")
                .candidateEmail("Candidate@Example.com")
                .active(1)
                .grantedAt(LocalDateTime.now().minusDays(1))
                .build();
        ProjectAccess anotherCandidate = ProjectAccess.builder()
                .id("access-other")
                .projectId("project-1")
                .candidateEmail("other@example.com")
                .active(1)
                .grantedAt(LocalDateTime.now())
                .build();
        when(projectAccessRepository.findByTenantIdAndProjectId(
                "tenant-1",
                "project-1"))
                .thenReturn(Flux.just(latest, duplicate, anotherCandidate));

        StepVerifier.create(projectService.getProjectUsers(
                        "project-1",
                        "recruiter-1"))
                .expectNext(latest, anotherCandidate)
                .verifyComplete();
    }

    @Test
    void revokeAccessDeactivatesEveryLegacyDuplicateRow() {
        ProjectAccess latest = ProjectAccess.builder()
                .id("access-latest")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .build();
        ProjectAccess duplicate = ProjectAccess.builder()
                .id("access-older")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .build();
        when(projectAccessRepository
                .findAllByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "tenant-1",
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.just(latest, duplicate));
        when(projectAccessRepository.save(any(ProjectAccess.class)))
                .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        StepVerifier.create(projectService.revokeAccess(
                        "project-1",
                        "Candidate@Example.com",
                        "recruiter-1"))
                .verifyComplete();

        assertEquals(0, latest.getActive());
        assertEquals(0, duplicate.getActive());
        verify(projectAccessRepository, times(2)).save(any(ProjectAccess.class));
    }

    private void stubAccessSave() {
        when(projectAccessRepository.save(any(ProjectAccess.class)))
                .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
    }
}
