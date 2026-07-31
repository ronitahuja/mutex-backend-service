package com.mutex.project.service;

import com.mutex.common.exception.ApiException;
import com.mutex.common.pagination.ReactivePageService;
import com.mutex.execution.model.ExecutionResult;
import com.mutex.project.dto.CreateProjectRequest;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.recruiter.model.ProjectAccess;
import com.mutex.recruiter.repository.ProjectAccessRepository;
import com.mutex.recruiter.service.ScreenRecordingService;
import com.mutex.terminal.service.DockerTerminalService;
import com.mongodb.client.result.UpdateResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class ProjectSessionServiceTest {

    @Test
    void candidateWorkspacePathsCannotEscapeOrBecomeShellInput() {
        assertEquals(
                "src/main.js",
                ProjectSessionService.requireSafeWorkspacePath("src/main.js"));
        assertThrows(
                com.mutex.common.exception.ApiException.class,
                () -> ProjectSessionService.requireSafeWorkspacePath("../secrets.txt"));
        assertThrows(
                com.mutex.common.exception.ApiException.class,
                () -> ProjectSessionService.requireSafeWorkspacePath("src/../../secrets.txt"));
        assertThrows(
                com.mutex.common.exception.ApiException.class,
                () -> ProjectSessionService.requireSafeWorkspacePath("/etc/passwd"));
        assertThrows(
                com.mutex.common.exception.ApiException.class,
                () -> ProjectSessionService.requireSafeWorkspacePath("src//main.js"));
    }

    @Test
    void candidateCannotReadOrEditRuntimeAndEnvironmentFiles() {
        assertEquals(
                "src/main.js",
                ProjectSessionService.requireCandidateWorkspacePath("src/main.js"));
        assertThrows(
                ApiException.class,
                () -> ProjectSessionService.requireCandidateWorkspacePath(
                        ".mutex-runtime.Dockerfile"));
        assertThrows(
                ApiException.class,
                () -> ProjectSessionService.requireCandidateWorkspacePath(".env"));
        assertThrows(
                ApiException.class,
                () -> ProjectSessionService.requireCandidateWorkspacePath(
                        "config/.env.example"));
        assertThrows(
                ApiException.class,
                () -> ProjectSessionService.requireCandidateWorkspacePath(
                        "config/production.env"));
    }

    @Mock
    private ProjectSessionRepository projectSessionRepository;
    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private DockerTerminalService dockerTerminalService;
    @Mock
    private ProjectAccessRepository projectAccessRepository;
    @Mock
    private ReactiveMongoTemplate reactiveMongoTemplate;
    @Mock
    private ScreenRecordingService screenRecordingService;
    @Mock
    private CandidateProjectReadinessService candidateProjectReadinessService;

    private ProjectSessionService projectSessionService;

    @BeforeEach
    void setUp() {
        projectSessionService = new ProjectSessionService(
                projectSessionRepository,
                projectRepository,
                dockerTerminalService,
                projectAccessRepository,
                reactiveMongoTemplate,
                screenRecordingService,
                candidateProjectReadinessService,
                org.mockito.Mockito.mock(ReactivePageService.class));
        lenient().when(projectRepository.findById(any(String.class)))
                .thenAnswer(invocation -> Mono.just(Project.builder()
                        .id(invocation.getArgument(0))
                        .name("Challenge")
                        .description("Description")
                        .dockerFilePath("Dockerfile")
                        .build()));
        lenient().when(candidateProjectReadinessService.requireReady(any(Project.class)))
                .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
    }

    @Test
    void scheduledExpiryMarksElapsedActiveSessionsWithoutCandidateActivity() {
        LocalDateTime now = LocalDateTime.now();
        when(reactiveMongoTemplate.updateMulti(
                any(Query.class),
                any(Update.class),
                eq(ProjectSession.class)))
                .thenReturn(Mono.just(UpdateResult.acknowledged(2, 2L, null)));

        StepVerifier.create(projectSessionService.expireElapsedSessionsAt(now))
                .expectNext(2L)
                .verifyComplete();

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        ArgumentCaptor<Update> updateCaptor = ArgumentCaptor.forClass(Update.class);
        verify(reactiveMongoTemplate).updateMulti(
                queryCaptor.capture(),
                updateCaptor.capture(),
                eq(ProjectSession.class));

        assertEquals(1, queryCaptor.getValue().getQueryObject().get("active"));
        assertEquals("ACTIVE", queryCaptor.getValue().getQueryObject().get("status"));
        assertEquals(
                now,
                ((org.bson.Document) queryCaptor.getValue()
                        .getQueryObject()
                        .get("expiresAt"))
                        .get("$lte"));
        assertEquals(
                "EXPIRED",
                ((org.bson.Document) updateCaptor.getValue()
                        .getUpdateObject()
                        .get("$set"))
                        .get("status"));
    }

    @Test
    void createsCandidateSessionAfterOtpUsingLatestActiveSessionLookup() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(1);
        ProjectAccess access = ProjectAccess.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(startedAt)
                .build();
        Project project = Project.builder()
                .id("project-1")
                .name("Backend challenge")
                .description("Build an API")
                .estimatedMinutes(45)
                .build();
        CreateProjectRequest request = new CreateProjectRequest(
                "Backend challenge",
                null,
                "project-1",
                null,
                null);

        when(projectAccessRepository
                .findAllByProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.just(access));
        when(projectRepository.findById("project-1")).thenReturn(Mono.just(project));
        when(projectSessionRepository
                .findFirstByProjectIdAndCandidateEmailAndActiveOrderByCreatedAtDesc(
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Mono.empty());
        when(projectSessionRepository.save(any(ProjectSession.class)))
                .thenAnswer(invocation -> {
                    ProjectSession session = invocation.getArgument(0);
                    session.setId("session-1");
                    return Mono.just(session);
                });

        StepVerifier.create(projectSessionService.createCandidateProjectSession(
                        request,
                        "candidate@example.com",
                        "CANDIDATE"))
                .assertNext(response -> {
                    assertEquals("session-1", response.id());
                    assertEquals("project-1", response.projectId());
                    assertEquals("candidate@example.com", response.userId());
                    assertEquals("ACTIVE", response.status());
                    assertNotNull(response.expiresAt());
                    assertEquals(startedAt, response.expiresAt().minusMinutes(45));
                })
                .verifyComplete();

        verify(projectSessionRepository)
                .findFirstByProjectIdAndCandidateEmailAndActiveOrderByCreatedAtDesc(
                        "project-1",
                        "candidate@example.com",
                        1);
    }

    @Test
    void identifiesProjectSpecificVerificationRequiredBeforeWorkspaceCreation() {
        ProjectAccess access = ProjectAccess.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .otpVerified(false)
                .build();
        CreateProjectRequest request = new CreateProjectRequest(
                "Backend challenge",
                null,
                "project-1",
                null,
                null);

        when(projectAccessRepository
                .findAllByProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.just(access));

        StepVerifier.create(projectSessionService.createCandidateProjectSession(
                        request,
                        "candidate@example.com",
                        "CANDIDATE"))
                .expectErrorSatisfies(error -> {
                    ApiException apiException = (ApiException) error;
                    assertEquals(403, apiException.getStatus().value());
                    assertEquals(
                            "CANDIDATE_VERIFICATION_REQUIRED",
                            apiException.getCode());
                })
                .verify();
    }

    @Test
    void preservesExpiredStatusEvenWhenDeadlineWasManuallyExtended() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(5);
        ProjectAccess access = ProjectAccess.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(startedAt)
                .build();
        ProjectSession session = ProjectSession.builder()
                .id("session-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .status("EXPIRED")
                .accessStartedAt(startedAt)
                .expiresAt(LocalDateTime.now().plusMinutes(20))
                .build();

        when(projectSessionRepository.findById("session-1"))
                .thenReturn(Mono.just(session));
        when(projectAccessRepository
                .findAllByProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.just(access));
        StepVerifier.create(projectSessionService.getProjectSessionById(
                        "session-1",
                        "candidate@example.com"))
                .assertNext(response -> assertEquals(
                        "EXPIRED",
                        response.status()))
                .verifyComplete();

        assertEquals("EXPIRED", session.getStatus());
        verify(projectSessionRepository, never()).save(session);
    }

    @Test
    void normalizesManuallyLowercasedActiveSessionStatus() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(5);
        ProjectAccess access = ProjectAccess.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(startedAt)
                .build();
        ProjectSession session = ProjectSession.builder()
                .id("session-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .status("active")
                .accessStartedAt(startedAt)
                .expiresAt(LocalDateTime.now().plusMinutes(20))
                .build();

        when(projectSessionRepository.findById("session-1"))
                .thenReturn(Mono.just(session));
        when(projectAccessRepository
                .findAllByProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.just(access));
        when(projectSessionRepository.save(session)).thenReturn(Mono.just(session));

        StepVerifier.create(projectSessionService.getAuthorizedCandidateSession(
                        "session-1",
                        "candidate@example.com"))
                .assertNext(response -> assertEquals("ACTIVE", response.getStatus()))
                .verifyComplete();

        assertEquals("ACTIVE", session.getStatus());
        verify(projectSessionRepository).save(session);
    }

    @Test
    void existingCandidateSessionCannotOpenWhenProjectIndexIsUnavailable() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(5);
        ProjectAccess access = ProjectAccess.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(startedAt)
                .build();
        ProjectSession session = ProjectSession.builder()
                .id("session-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .status("ACTIVE")
                .accessStartedAt(startedAt)
                .expiresAt(LocalDateTime.now().plusMinutes(20))
                .build();

        when(projectSessionRepository.findById("session-1"))
                .thenReturn(Mono.just(session));
        when(projectAccessRepository
                .findAllByProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.just(access));
        when(candidateProjectReadinessService.requireReady(any(Project.class)))
                .thenReturn(Mono.error(new ApiException(
                        CandidateProjectReadinessService.ERROR_MESSAGE,
                        org.springframework.http.HttpStatus.CONFLICT,
                        CandidateProjectReadinessService.ERROR_CODE)));

        StepVerifier.create(projectSessionService.getProjectSessionById(
                        "session-1",
                        "candidate@example.com"))
                .expectErrorSatisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertEquals(
                            CandidateProjectReadinessService.ERROR_CODE,
                            exception.getCode());
                })
                .verify();
    }

    @Test
    void legacySubmittedSessionCanContinueWorkingBeforeDeadline() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(5);
        ProjectAccess access = ProjectAccess.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(startedAt)
                .build();
        ProjectSession session = ProjectSession.builder()
                .id("session-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .status("SUBMITTED")
                .accessStartedAt(startedAt)
                .expiresAt(LocalDateTime.now().plusMinutes(20))
                .build();

        when(projectSessionRepository.findById("session-1"))
                .thenReturn(Mono.just(session));
        when(projectAccessRepository
                .findAllByProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.just(access));
        when(projectSessionRepository.save(session))
                .thenReturn(Mono.just(session));

        StepVerifier.create(projectSessionService.getAuthorizedCandidateSession(
                        "session-1",
                        "candidate@example.com"))
                .assertNext(workspace -> assertEquals(
                        "ACTIVE",
                        workspace.getStatus()))
                .verifyComplete();
    }

    @Test
    void legacySubmittedSessionReturnsToActiveBeforeDeadline() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(5);
        ProjectAccess access = ProjectAccess.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(startedAt)
                .build();
        ProjectSession session = ProjectSession.builder()
                .id("session-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .status("SUBMITTED")
                .accessStartedAt(startedAt)
                .expiresAt(LocalDateTime.now().plusMinutes(20))
                .build();

        when(projectSessionRepository.findById("session-1"))
                .thenReturn(Mono.just(session));
        when(projectAccessRepository
                .findAllByProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.just(access));
        when(projectSessionRepository.save(session))
                .thenReturn(Mono.just(session));

        StepVerifier.create(projectSessionService.getCandidateWorkspaceSession(
                        "session-1",
                        "candidate@example.com"))
                .assertNext(workspace -> assertEquals(
                        "ACTIVE",
                        workspace.getStatus()))
                .verifyComplete();
    }

    @Test
    void repeatedSubmissionsUpdateLatestResultAndKeepSessionActive() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(5);
        ProjectAccess access = ProjectAccess.builder()
                .id("access-1")
                .tenantId("tenant-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(startedAt)
                .build();
        ProjectSession session = ProjectSession.builder()
                .id("session-1")
                .tenantId("tenant-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .status("ACTIVE")
                .accessStartedAt(startedAt)
                .expiresAt(LocalDateTime.now().plusMinutes(20))
                .build();
        ExecutionResult result = ExecutionResult.builder()
                .passedTests(4)
                .totalTests(5)
                .build();
        ExecutionResult latestResult = ExecutionResult.builder()
                .passedTests(5)
                .totalTests(5)
                .build();

        when(projectAccessRepository.findByIdAndTenantId(
                "access-1",
                "tenant-1"))
                .thenReturn(Mono.just(access));
        when(projectSessionRepository.findByIdAndTenantId(
                "session-1",
                "tenant-1"))
                .thenReturn(Mono.just(session));
        when(projectSessionRepository.save(session))
                .thenReturn(Mono.just(session));
        when(projectRepository.findByIdAndTenantId(
                "project-1",
                "tenant-1"))
                .thenReturn(Mono.just(Project.builder()
                        .id("project-1")
                        .tenantId("tenant-1")
                        .name("Challenge")
                        .build()));

        StepVerifier.create(projectSessionService.submitProjectSession(
                        "session-1",
                        "candidate@example.com",
                        "project-1",
                        "access-1",
                        "tenant-1",
                        result)
                .then(Mono.defer(() ->
                        projectSessionService.submitProjectSession(
                                "session-1",
                                "candidate@example.com",
                                "project-1",
                                "access-1",
                                "tenant-1",
                                latestResult))))
                .assertNext(response -> {
                    assertEquals("ACTIVE", response.status());
                    assertEquals("ACTIVE", session.getStatus());
                    assertEquals(5, session.getLastSubmissionPassedTests());
                    assertEquals(5, session.getLastSubmissionTotalTests());
                    assertNotNull(session.getLastSubmissionAt());
                    assertNotNull(session.getLastSubmissionElapsedSeconds());
                })
                .verifyComplete();
    }

    @Test
    void finishingActiveSessionStopsRuntimeAndMarksItCompleted() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(5);
        ProjectAccess access = ProjectAccess.builder()
                .id("access-1")
                .tenantId("tenant-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(startedAt)
                .build();
        ProjectSession session = ProjectSession.builder()
                .id("session-1")
                .tenantId("tenant-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .status("ACTIVE")
                .accessStartedAt(startedAt)
                .expiresAt(LocalDateTime.now().plusMinutes(20))
                .build();

        when(projectAccessRepository.findByIdAndTenantId(
                "access-1",
                "tenant-1"))
                .thenReturn(Mono.just(access));
        when(projectSessionRepository.findByIdAndTenantId(
                "session-1",
                "tenant-1"))
                .thenReturn(Mono.just(session));
        when(dockerTerminalService.stopCandidateSession("session-1"))
                .thenReturn(Mono.empty());
        when(projectSessionRepository.save(session))
                .thenReturn(Mono.just(session));
        when(projectRepository.findByIdAndTenantId(
                "project-1",
                "tenant-1"))
                .thenReturn(Mono.just(Project.builder()
                        .id("project-1")
                        .tenantId("tenant-1")
                        .name("Challenge")
                        .build()));

        StepVerifier.create(projectSessionService.finishProjectSession(
                        "session-1",
                        "candidate@example.com",
                        "project-1",
                        "access-1",
                        "tenant-1"))
                .assertNext(response -> assertEquals(
                        "COMPLETED",
                        response.status()))
                .verifyComplete();

        verify(dockerTerminalService).stopCandidateSession("session-1");
        verify(projectSessionRepository).save(session);
    }

    @Test
    void candidateTokenCannotCrossIntoAnotherInvitationSession() {
        LocalDateTime tokenStartedAt =
                LocalDateTime.now().minusMinutes(5);
        ProjectAccess tokenAccess = ProjectAccess.builder()
                .id("access-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(tokenStartedAt)
                .build();
        ProjectSession otherInvitationSession =
                ProjectSession.builder()
                        .id("session-2")
                        .projectId("project-1")
                        .candidateEmail("candidate@example.com")
                        .status("ACTIVE")
                        .accessStartedAt(
                                tokenStartedAt.minusDays(1))
                        .expiresAt(LocalDateTime.now()
                                .plusMinutes(20))
                        .build();

        when(projectAccessRepository.findById("access-1"))
                .thenReturn(Mono.just(tokenAccess));
        when(projectSessionRepository.findById("session-2"))
                .thenReturn(Mono.just(otherInvitationSession));

        StepVerifier.create(projectSessionService
                        .getAuthorizedCandidateSession(
                                "session-2",
                                "candidate@example.com",
                                "project-1",
                                "access-1"))
                .expectErrorMatches(error ->
                        error instanceof ApiException apiException
                                && apiException.getStatus().value()
                                == 403)
                .verify();
    }

    @Test
    void timerTimeoutFinalizesRecordingStopsContainerAndAutoSubmits() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(30);
        LocalDateTime expiresAt = LocalDateTime.now().minusSeconds(1);
        ProjectAccess access = ProjectAccess.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(startedAt)
                .build();
        ProjectSession session = ProjectSession.builder()
                .id("session-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .status("ACTIVE")
                .accessStartedAt(startedAt)
                .expiresAt(expiresAt)
                .build();

        when(projectSessionRepository.findById("session-1"))
                .thenReturn(Mono.just(session));
        when(projectAccessRepository
                .findAllByProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.just(access));
        when(screenRecordingService.completeRecordingIfPresent(
                "session-1",
                "candidate@example.com"))
                .thenReturn(Mono.empty());
        when(dockerTerminalService.stopCandidateSession("session-1"))
                .thenReturn(Mono.empty());
        when(projectSessionRepository.save(session)).thenReturn(Mono.just(session));

        StepVerifier.create(projectSessionService.completeTimedOutSession(
                        "session-1",
                        "candidate@example.com"))
                .assertNext(response -> {
                    assertEquals("SUBMITTED", response.status());
                    assertEquals(expiresAt, response.submittedAt());
                    assertEquals(0, response.remainingSeconds());
                })
                .verifyComplete();

        org.mockito.InOrder order = inOrder(
                screenRecordingService,
                dockerTerminalService,
                projectSessionRepository);
        order.verify(screenRecordingService).completeRecordingIfPresent(
                "session-1",
                "candidate@example.com");
        order.verify(dockerTerminalService).stopCandidateSession("session-1");
        order.verify(projectSessionRepository).save(session);
    }

    @Test
    void timerTimeoutCannotEndSessionBeforeDeadline() {
        LocalDateTime startedAt = LocalDateTime.now();
        ProjectAccess access = ProjectAccess.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(startedAt)
                .build();
        ProjectSession session = ProjectSession.builder()
                .id("session-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .status("ACTIVE")
                .accessStartedAt(startedAt)
                .expiresAt(LocalDateTime.now().plusMinutes(20))
                .build();

        when(projectSessionRepository.findById("session-1"))
                .thenReturn(Mono.just(session));
        when(projectAccessRepository
                .findAllByProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.just(access));

        StepVerifier.create(projectSessionService.completeTimedOutSession(
                        "session-1",
                        "candidate@example.com"))
                .expectErrorSatisfies(error -> {
                    ApiException apiException = (ApiException) error;
                    assertEquals(409, apiException.getStatus().value());
                })
                .verify();
    }

    @Test
    void timerTimeoutCannotStopSubmittedReviewBeforeDeadline() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(5);
        ProjectAccess access = ProjectAccess.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(startedAt)
                .build();
        ProjectSession session = ProjectSession.builder()
                .id("session-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .status("SUBMITTED")
                .accessStartedAt(startedAt)
                .expiresAt(LocalDateTime.now().plusMinutes(20))
                .build();

        when(projectSessionRepository.findById("session-1"))
                .thenReturn(Mono.just(session));
        when(projectAccessRepository
                .findAllByProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.just(access));

        StepVerifier.create(projectSessionService.completeTimedOutSession(
                        "session-1",
                        "candidate@example.com"))
                .expectErrorSatisfies(error -> {
                    ApiException apiException = (ApiException) error;
                    assertEquals(409, apiException.getStatus().value());
                })
                .verify();

        verify(dockerTerminalService, never())
                .stopCandidateSession("session-1");
    }

    @Test
    void autoSubmittedTimeoutRemainsSubmittedAfterDeadline() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(30);
        LocalDateTime submittedAt = LocalDateTime.now().minusSeconds(1);
        ProjectAccess access = ProjectAccess.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .active(1)
                .otpVerified(true)
                .startedAt(startedAt)
                .build();
        ProjectSession session = ProjectSession.builder()
                .id("session-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .status("SUBMITTED")
                .submittedAt(submittedAt)
                .accessStartedAt(startedAt)
                .expiresAt(submittedAt)
                .build();

        when(projectSessionRepository.findById("session-1"))
                .thenReturn(Mono.just(session));
        when(projectAccessRepository
                .findAllByProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        "project-1",
                        "candidate@example.com",
                        1))
                .thenReturn(Flux.just(access));

        StepVerifier.create(projectSessionService.getProjectSessionById(
                        "session-1",
                        "candidate@example.com"))
                .assertNext(response -> {
                    assertEquals("SUBMITTED", response.status());
                    assertEquals(submittedAt, response.submittedAt());
                })
                .verifyComplete();
    }
}
