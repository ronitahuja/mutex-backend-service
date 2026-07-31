package com.mutex.recruiter.controller;

import com.mutex.ai.service.CodeIndexingService;
import com.mutex.ai.service.LlmModelFetchService;
import com.mutex.ai.service.mcp.McpService;
import com.mutex.common.dto.PageResponse;
import com.mutex.common.pagination.ReactivePageService;
import com.mutex.auth.security.TenantRequestScope;
import com.mutex.storage.R2StorageService;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.project.service.ProjectGeneratorService;
import com.mutex.project.service.ProjectService;
import com.mutex.project.service.ProjectSessionService;
import com.mutex.recruiter.dto.CreateRecruiterProjectRequest;
import com.mutex.recruiter.dto.ProjectAccessResponse;
import com.mutex.recruiter.model.InvitationDeliveryStatus;
import com.mutex.recruiter.model.ProjectAccess;
import com.mutex.recruiter.service.ScreenRecordingService;
import com.mutex.terminal.handler.ScreenStreamWebSocketHandler;
import com.mutex.terminal.model.ProjectImage;
import com.mutex.terminal.service.ProjectImageService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.Authentication;
import org.springframework.http.codec.multipart.FilePart;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

@ExtendWith(MockitoExtension.class)
class RecruiterControllerPreparationTest {

    @Mock
    private LlmModelFetchService llmModelFetchService;
    @Mock
    private McpService mcpService;
    @Mock
    private CodeIndexingService codeIndexingService;
    @Mock
    private ProjectService projectService;
    @Mock
    private ProjectGeneratorService projectGeneratorService;
    @Mock
    private ScreenRecordingService screenRecordingService;
    @Mock
    private R2StorageService r2StorageService;
    @Mock
    private ProjectImageService projectImageService;
    @Mock
    private ProjectSessionRepository projectSessionRepository;
    @Mock
    private ProjectSessionService projectSessionService;
    @Mock
    private ScreenStreamWebSocketHandler screenStreamWebSocketHandler;
    @Mock
    private ReactivePageService reactivePageService;
    @Mock
    private Authentication authentication;
    @Mock
    private CreateRecruiterProjectRequest request;
    @Mock
    private FilePart filePart;

    @InjectMocks
    private RecruiterController recruiterController;

    @BeforeEach
    void tenantScope() {
        org.mockito.Mockito.lenient()
                .when(authentication.getDetails())
                .thenReturn(new TenantRequestScope("tenant-1"));
    }

    @Test
    void createDraftPersistsBeforeOpeningTheWizard() {
        Project draft = Project.builder()
                .id("draft-1")
                .ownerId("recruiter-1")
                .name(ProjectService.UNTITLED_CHALLENGE_NAME)
                .status("DRAFT")
                .build();
        when(authentication.getName()).thenReturn("recruiter-1");
        when(projectService.createDraft("recruiter-1", "tenant-1"))
                .thenReturn(Mono.just(draft));

        StepVerifier.create(recruiterController.createDraft(authentication))
                .assertNext(response -> {
                    assertEquals("draft-1", response.getData().getId());
                    assertEquals("DRAFT", response.getData().getStatus());
                })
                .verifyComplete();
    }

    @Test
    void ordinaryProjectUpdateDoesNotPrepareDockerOrStartIndexing() {
        Project project = Project.builder()
                .id("project-1")
                .ownerId("recruiter-1")
                .projectArchiveKey("projects/project-1.zip")
                .build();
        when(authentication.getName()).thenReturn("recruiter-1");
        when(projectService.updateProject(
                "project-1",
                request,
                "recruiter-1",
                "tenant-1"))
                .thenReturn(Mono.just(project));

        StepVerifier.create(recruiterController.updateProject(
                        "project-1",
                        request,
                        authentication))
                .expectNextCount(1)
                .verifyComplete();

        verify(projectImageService, never())
                .rebuildProjectImage(
                        "project-1",
                        "recruiter-1",
                        "tenant-1");
        verify(codeIndexingService, never())
                .indexProject("project-1", "tenant-1");
    }

    @Test
    void finalSavePreparesDockerWithoutReindexingTheUploadedProject() {
        Project project = Project.builder()
                .id("project-1")
                .ownerId("recruiter-1")
                .projectArchiveKey("projects/project-1.zip")
                .build();
        ProjectImage image = ProjectImage.builder()
                .id("image-1")
                .projectId("project-1")
                .status("READY")
                .build();
        when(authentication.getName()).thenReturn("recruiter-1");
        when(projectService.updateProject(
                "project-1",
                request,
                "recruiter-1",
                "tenant-1"))
                .thenReturn(Mono.just(project));
        when(projectImageService.rebuildProjectImage(
                "project-1",
                "recruiter-1",
                "tenant-1"))
                .thenReturn(Mono.just(image));
        when(projectService.getProjectById(
                "project-1",
                "recruiter-1",
                "tenant-1"))
                .thenReturn(Mono.just(project));

        StepVerifier.create(recruiterController.finalizeProject(
                        "project-1",
                        request,
                        authentication))
                .expectNextCount(1)
                .verifyComplete();

        verify(projectImageService)
                .rebuildProjectImage(
                        "project-1",
                        "recruiter-1",
                        "tenant-1");
        verify(codeIndexingService, never())
                .indexProject("project-1", "tenant-1");
    }

    @Test
    void projectUploadStartsFullIndexingWithoutBuildingDocker() {
        Project project = Project.builder()
                .id("project-1")
                .ownerId("recruiter-1")
                .build();
        when(authentication.getName()).thenReturn("recruiter-1");
        when(projectService.getProjectById(
                "project-1",
                "recruiter-1",
                "tenant-1"))
                .thenReturn(Mono.just(project));
        when(r2StorageService.saveProjectZip("project-1", filePart))
                .thenReturn(Mono.just("projects/project-1.zip"));
        when(projectService.saveProject(project)).thenReturn(Mono.just(project));
        when(codeIndexingService.indexProject("project-1", "tenant-1"))
                .thenReturn(Mono.empty());

        StepVerifier.create(recruiterController.uploadProjectFiles(
                        "project-1",
                        filePart,
                        authentication))
                .assertNext(response -> assertEquals(
                        "projects/project-1.zip",
                        response.getData().get("key")))
                .verifyComplete();

        verify(codeIndexingService).indexProject(
                "project-1",
                "tenant-1");
        verify(projectImageService, never())
                .rebuildProjectImage(
                        "project-1",
                        "recruiter-1",
                        "tenant-1");
        assertEquals("NONE", project.getImageStatus());
    }

    @Test
    void projectWithoutAnArchiveReturnsAnEmptyFileTree() {
        Project project = Project.builder()
                .id("project-1")
                .ownerId("recruiter-1")
                .build();
        when(authentication.getName()).thenReturn("recruiter-1");
        when(projectService.getProjectById(
                "project-1",
                "recruiter-1",
                "tenant-1"))
                .thenReturn(Mono.just(project));

        StepVerifier.create(recruiterController.getProjectFilesTree(
                        "project-1",
                        authentication,
                        0,
                        100))
                .assertNext(response -> {
                    assertTrue(response.getData().items().isEmpty());
                    assertEquals(
                            0,
                            response.getData().totalElements());
                })
                .verifyComplete();

        verify(r2StorageService, never()).getZipFileTree(
                any(String.class),
                any(com.mutex.common.pagination.PageSpec.class));
    }

    @Test
    void fileUpdateRebuildsTheWholeProjectIndexAndLeavesRuntimeForFinalSave() {
        Project project = Project.builder()
                .id("project-1")
                .ownerId("recruiter-1")
                .projectArchiveKey("projects/project-1.zip")
                .indexingStatus("COMPLETED")
                .indexedChunkCount(3)
                .imageStatus("READY")
                .build();
        com.mutex.project.dto.FileContentRequest fileRequest =
                new com.mutex.project.dto.FileContentRequest(
                        "class App {}",
                        "java");
        when(authentication.getName()).thenReturn("recruiter-1");
        when(projectService.getProjectById(
                "project-1",
                "recruiter-1",
                "tenant-1"))
                .thenReturn(Mono.just(project));
        when(r2StorageService.updateFileInZip(
                "projects/project-1.zip",
                "src/App.java",
                "class App {}"))
                .thenReturn(Mono.empty());
        when(projectService.saveProject(project)).thenReturn(Mono.just(project));
        when(codeIndexingService.indexProject("project-1", "tenant-1"))
                .thenReturn(Mono.empty());

        StepVerifier.create(recruiterController.updateProjectFile(
                        "project-1",
                        "src/App.java",
                        fileRequest,
                        authentication))
                .expectNextCount(1)
                .verifyComplete();

        verify(codeIndexingService).indexProject(
                "project-1",
                "tenant-1");
        assertEquals("NONE", project.getImageStatus());
        assertEquals("COMPLETED", project.getIndexingStatus());
        assertEquals(3, project.getIndexedChunkCount());
    }

    @Test
    void fileDeletionRebuildsTheWholeProjectIndex() {
        Project project = Project.builder()
                .id("project-1")
                .ownerId("recruiter-1")
                .projectArchiveKey("projects/project-1.zip")
                .imageStatus("READY")
                .build();
        when(authentication.getName()).thenReturn("recruiter-1");
        when(projectService.getProjectById(
                "project-1",
                "recruiter-1",
                "tenant-1"))
                .thenReturn(Mono.just(project));
        when(r2StorageService.deleteFileFromZip(
                "projects/project-1.zip",
                "src/Old.java"))
                .thenReturn(Mono.empty());
        when(projectService.saveProject(project)).thenReturn(Mono.just(project));
        when(codeIndexingService.indexProject("project-1", "tenant-1"))
                .thenReturn(Mono.empty());

        StepVerifier.create(recruiterController.deleteProjectFile(
                        "project-1",
                        "src/Old.java",
                        authentication))
                .expectNextCount(1)
                .verifyComplete();

        verify(codeIndexingService).indexProject(
                "project-1",
                "tenant-1");
        assertEquals("NONE", project.getImageStatus());
    }

    @Test
    void candidateAccessUsesLatestSubmissionTimeAsCompletedAt() {
        LocalDateTime completedAt = LocalDateTime.now();
        LocalDateTime startedAt = completedAt.minusMinutes(45);
        ProjectAccess access = ProjectAccess.builder()
                .id("access-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .startedAt(startedAt)
                .build();
        ProjectSession submittedSession = ProjectSession.builder()
                .id("session-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .status("SUBMITTED")
                .submittedAt(completedAt)
                .lastSubmissionAt(completedAt.minusMinutes(1))
                .lastSubmissionPassedTests(7)
                .lastSubmissionTotalTests(8)
                .lastSubmissionElapsedSeconds(2_640L)
                .accessStartedAt(startedAt)
                .build();

        when(authentication.getName()).thenReturn("recruiter-1");
        stubProjectAccess(access);
        when(projectSessionRepository
                .findAllByTenantIdAndProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
                        "tenant-1",
                        "project-1",
                        "candidate@example.com",
                        startedAt,
                        1))
                .thenReturn(Flux.just(submittedSession));

        StepVerifier.create(recruiterController.getProjectAccess(
                        "project-1",
                        authentication,
                        0,
                        20,
                        "",
                        "grantedAt",
                        "desc"))
                .assertNext(response -> {
                    assertEquals(
                            completedAt,
                            response.getData().items().getFirst().completedAt());
                    assertEquals(
                            "SUBMITTED",
                            response.getData().items().getFirst().sessionStatus());
                    assertEquals(
                            7,
                            response.getData().items().getFirst()
                                    .lastSubmissionPassedTests());
                    assertEquals(
                            8,
                            response.getData().items().getFirst()
                                    .lastSubmissionTotalTests());
                    assertEquals(
                            2_640L,
                            response.getData().items().getFirst()
                                    .lastSubmissionElapsedSeconds());
                })
                .verifyComplete();
    }

    @Test
    void candidateAccessTreatsPastDeadlineSessionAsExpired() {
        LocalDateTime startedAt = LocalDateTime.now().minusHours(1);
        ProjectAccess access = ProjectAccess.builder()
                .id("access-expired")
                .projectId("project-1")
                .candidateEmail("expired@example.com")
                .active(1)
                .startedAt(startedAt)
                .build();
        ProjectSession expiredSession = ProjectSession.builder()
                .id("session-expired")
                .projectId("project-1")
                .candidateEmail("expired@example.com")
                .status("ACTIVE")
                .expiresAt(LocalDateTime.now().minusSeconds(1))
                .accessStartedAt(startedAt)
                .build();

        when(authentication.getName()).thenReturn("recruiter-1");
        stubProjectAccess(access);
        when(projectSessionRepository
                .findAllByTenantIdAndProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
                        "tenant-1",
                        "project-1",
                        "expired@example.com",
                        startedAt,
                        1))
                .thenReturn(Flux.just(expiredSession));

        StepVerifier.create(recruiterController.getProjectAccess(
                        "project-1",
                        authentication,
                        0,
                        20,
                        "",
                        "grantedAt",
                        "desc"))
                .assertNext(response -> assertEquals(
                        "EXPIRED",
                        response.getData().items().getFirst().sessionStatus()))
                .verifyComplete();
    }

    @Test
    void candidateAccessPrefersAnyCurrentSessionOverNewerEndedSession() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(10);
        ProjectAccess access = ProjectAccess.builder()
                .id("access-live")
                .projectId("project-1")
                .candidateEmail("live@example.com")
                .active(1)
                .startedAt(startedAt)
                .build();
        ProjectSession newerEndedSession = ProjectSession.builder()
                .id("session-newer-ended")
                .projectId("project-1")
                .candidateEmail("live@example.com")
                .status("SUBMITTED")
                .submittedAt(LocalDateTime.now().minusMinutes(1))
                .accessStartedAt(startedAt)
                .build();
        ProjectSession currentSession = ProjectSession.builder()
                .id("session-current")
                .projectId("project-1")
                .candidateEmail("live@example.com")
                .status("ACTIVE")
                .expiresAt(LocalDateTime.now().plusMinutes(20))
                .accessStartedAt(startedAt)
                .build();

        when(authentication.getName()).thenReturn("recruiter-1");
        stubProjectAccess(access);
        when(projectSessionRepository
                .findAllByTenantIdAndProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
                        "tenant-1",
                        "project-1",
                        "live@example.com",
                        startedAt,
                        1))
                .thenReturn(Flux.just(newerEndedSession, currentSession));
        when(screenStreamWebSocketHandler.hasActiveSender(
                "project-1",
                "live@example.com"))
                .thenReturn(true);

        StepVerifier.create(recruiterController.getProjectAccess(
                        "project-1",
                        authentication,
                        0,
                        20,
                        "",
                        "grantedAt",
                        "desc"))
                .assertNext(response -> {
                    assertEquals(
                            "ACTIVE",
                            response.getData().items().getFirst().sessionStatus());
                    assertTrue(response.getData().items().getFirst().screenLive());
                })
                .verifyComplete();
    }

    @Test
    void candidateAccessWithoutSessionDoesNotGuessLiveStatus() {
        ProjectAccess access = ProjectAccess.builder()
                .id("access-invited")
                .projectId("project-1")
                .candidateEmail("invited@example.com")
                .active(1)
                .build();

        when(authentication.getName()).thenReturn("recruiter-1");
        stubProjectAccess(access);

        StepVerifier.create(recruiterController.getProjectAccess(
                        "project-1",
                        authentication,
                        0,
                        20,
                        "",
                        "grantedAt",
                        "desc"))
                .assertNext(response -> assertNull(
                        response.getData().items().getFirst().sessionStatus()))
                .verifyComplete();
    }

    @Test
    void newInvitationDoesNotInheritAnEarlierCompletedAttempt() {
        ProjectAccess access = ProjectAccess.builder()
                .id("access-new-invite")
                .projectId("project-1")
                .candidateEmail("returning@example.com")
                .active(1)
                .otpVerified(false)
                .startedAt(null)
                .invitationStatus(InvitationDeliveryStatus.INVITED)
                .invitationTokenHash("new-invitation-token-hash")
                .build();

        when(authentication.getName()).thenReturn("recruiter-1");
        stubProjectAccess(access);

        StepVerifier.create(recruiterController.getProjectAccess(
                        "project-1",
                        authentication,
                        0,
                        20,
                        "",
                        "grantedAt",
                        "desc"))
                .assertNext(response -> {
                    ProjectAccessResponse candidate =
                            response.getData().items().getFirst();
                    assertEquals("INVITED", candidate.status());
                    assertNull(candidate.completedAt());
                    assertNull(candidate.sessionStatus());
                })
                .verifyComplete();
    }

    @Test
    void candidateAccessExposesConnectedScreenEvenWhenHistoricalStatusIsEnded() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(2);
        ProjectAccess access = ProjectAccess.builder()
                .id("access-connected")
                .projectId("project-1")
                .candidateEmail("connected@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(startedAt)
                .build();
        ProjectSession historicalSession = ProjectSession.builder()
                .id("session-historical")
                .projectId("project-1")
                .candidateEmail("connected@example.com")
                .status("SUBMITTED")
                .submittedAt(LocalDateTime.now().minusDays(1))
                .accessStartedAt(startedAt)
                .build();

        when(authentication.getName()).thenReturn("recruiter-1");
        stubProjectAccess(access);
        when(projectSessionRepository
                .findAllByTenantIdAndProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
                        "tenant-1",
                        "project-1",
                        "connected@example.com",
                        startedAt,
                        1))
                .thenReturn(Flux.just(historicalSession));
        when(screenStreamWebSocketHandler.hasActiveSender(
                "project-1",
                "connected@example.com"))
                .thenReturn(true);

        StepVerifier.create(recruiterController.getProjectAccess(
                        "project-1",
                        authentication,
                        0,
                        20,
                        "",
                        "grantedAt",
                        "desc"))
                .assertNext(response -> {
                    assertEquals(
                            "SUBMITTED",
                            response.getData().items().getFirst().sessionStatus());
                    assertTrue(response.getData().items().getFirst().screenLive());
                })
                .verifyComplete();
    }

    private void stubProjectAccess(ProjectAccess access) {
        access.setTenantId("tenant-1");
        when(projectService.getProjectById(
                "project-1",
                "recruiter-1",
                "tenant-1"))
                .thenReturn(Mono.just(Project.builder()
                        .id("project-1")
                        .ownerId("recruiter-1")
                        .build()));
        when(reactivePageService.find(
                any(),
                any(),
                eq(ProjectAccess.class)))
                .thenReturn(Mono.just(PageResponse.of(
                        List.of(access),
                        0,
                        20,
                        1)));
    }
}
