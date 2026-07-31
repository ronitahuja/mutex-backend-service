package com.mutex.recruiter.service;

import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.recruiter.model.ScreenRecording;
import com.mutex.recruiter.repository.ScreenRecordingRepository;
import com.mutex.storage.R2StorageService;
import com.mutex.common.pagination.ReactivePageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ScreenRecordingServiceTest {

    @Mock
    private ScreenRecordingRepository screenRecordingRepository;
    @Mock
    private RecruiterUserRepository recruiterUserRepository;
    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private ProjectSessionRepository projectSessionRepository;
    @Mock
    private R2StorageService r2StorageService;
    @Mock
    private ReactivePageService reactivePageService;

    private ScreenRecordingService screenRecordingService;

    @BeforeEach
    void setUp() {
        screenRecordingService = new ScreenRecordingService(
                screenRecordingRepository,
                recruiterUserRepository,
                projectRepository,
                projectSessionRepository,
                r2StorageService,
                reactivePageService);
    }

    @Test
    void firstSegmentCreatesOneRecordingForTheExactCandidateSession() {
        stubActiveCandidateSession();
        when(screenRecordingRepository
                .findFirstByProjectSessionIdAndActiveOrderByStartedAtDesc(
                        "session-1",
                        1))
                .thenReturn(Mono.empty());
        when(screenRecordingRepository.save(any(ScreenRecording.class)))
                .thenAnswer(invocation -> {
                    ScreenRecording recording = invocation.getArgument(0);
                    recording.setId("recording-1");
                    return Mono.just(recording);
                });

        StepVerifier.create(screenRecordingService.prepareRecording(
                        "session-1",
                        "project-1",
                        "candidate@example.com"))
                .assertNext(recording -> {
                    assertEquals("session-1", recording.getProjectSessionId());
                    assertEquals("project-1", recording.getProjectId());
                    assertEquals(
                            "candidate@example.com",
                            recording.getCandidateEmail());
                    assertEquals(
                            "recordings/project-1/session-1/screen.webm",
                            recording.getStorageKey());
                    assertEquals("RECORDING", recording.getStatus());
                })
                .verifyComplete();
    }

    @Test
    void resumedCaptureCreatesANewRecordingAfterCompletion() {
        stubActiveCandidateSession();
        ScreenRecording completed = ScreenRecording.builder()
                .id("recording-1")
                .projectSessionId("session-1")
                .storageKey("recordings/project-1/session-1/screen.webm")
                .status("COMPLETED")
                .build();
        when(screenRecordingRepository
                .findFirstByProjectSessionIdAndActiveOrderByStartedAtDesc(
                        "session-1",
                        1))
                .thenReturn(Mono.just(completed));
        when(screenRecordingRepository.save(any(ScreenRecording.class)))
                .thenAnswer(invocation -> {
                    ScreenRecording recording = invocation.getArgument(0);
                    recording.setId("recording-2");
                    return Mono.just(recording);
                });

        StepVerifier.create(screenRecordingService.prepareRecording(
                        "session-1",
                        "project-1",
                        "candidate@example.com"))
                .assertNext(recording -> {
                    assertEquals("recording-2", recording.getId());
                    assertEquals("RECORDING", recording.getStatus());
                    assertNotEquals(
                            completed.getStorageKey(),
                            recording.getStorageKey());
                    assertTrue(recording.getStorageKey().startsWith(
                            "recordings/project-1/session-1/screen-"));
                    assertTrue(recording.getStorageKey().endsWith(".webm"));
                })
                .verifyComplete();
    }

    @Test
    void persistedVideoSizeUpdatesWithoutStoringPartKeys() {
        ScreenRecording recording = ScreenRecording.builder()
                .id("recording-1")
                .projectSessionId("session-1")
                .storageKey("recordings/project-1/session-1/screen.webm")
                .status("RECORDING")
                .totalSizeBytes(512)
                .build();
        when(screenRecordingRepository.findById("recording-1"))
                .thenReturn(Mono.just(recording));
        when(screenRecordingRepository.save(recording))
                .thenReturn(Mono.just(recording));

        StepVerifier.create(screenRecordingService.recordPersistedSize(
                        "recording-1",
                        1,
                        768))
                .assertNext(saved -> {
                    assertEquals(768, saved.getTotalSizeBytes());
                    assertEquals(
                            "recordings/project-1/session-1/screen.webm",
                            saved.getStorageKey());
                })
                .verifyComplete();
    }

    @Test
    void completionFinalizesTheSingleCandidateVideo() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(5);
        ScreenRecording recording = ScreenRecording.builder()
                .id("recording-1")
                .projectSessionId("session-1")
                .candidateEmail("candidate@example.com")
                .storageKey("recordings/project-1/session-1/screen.webm")
                .status("RECORDING")
                .startedAt(startedAt)
                .totalSizeBytes(1_024)
                .build();
        when(screenRecordingRepository
                .findFirstByProjectSessionIdAndActiveOrderByStartedAtDesc(
                        "session-1",
                        1))
                .thenReturn(Mono.just(recording));
        when(screenRecordingRepository.save(recording))
                .thenReturn(Mono.just(recording));
        when(r2StorageService.completeRecording(recording.getStorageKey()))
                .thenReturn(Mono.just(1_024L));

        StepVerifier.create(screenRecordingService.completeRecordingIfPresent(
                        "session-1",
                        "candidate@example.com"))
                .verifyComplete();

        assertEquals("COMPLETED", recording.getStatus());
        assertTrue(recording.getDurationSeconds() >= 300);
    }

    @Test
    void candidateRecordingUploadRequiresTheExactActiveSession() {
        stubActiveCandidateSession();

        StepVerifier.create(screenRecordingService.authorizeCandidateRecording(
                        "session-1",
                        "project-1",
                        "candidate@example.com"))
                .expectNextMatches(session -> "session-1".equals(session.getId()))
                .verifyComplete();
    }

    @Test
    void candidateRecordingCanFinalizeWhileSubmissionResultsAreVisible() {
        stubCandidateSession("SUBMITTED");

        StepVerifier.create(screenRecordingService.authorizeCandidateRecording(
                        "session-1",
                        "project-1",
                        "candidate@example.com"))
                .expectNextMatches(session ->
                        "SUBMITTED".equals(session.getStatus()))
                .verifyComplete();
    }

    private void stubActiveCandidateSession() {
        stubCandidateSession("ACTIVE");
    }

    private void stubCandidateSession(String status) {
        ProjectSession session = ProjectSession.builder()
                .id("session-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .status(status)
                .expiresAt(LocalDateTime.now().plusHours(1))
                .build();
        Project project = Project.builder()
                .id("project-1")
                .ownerId("recruiter-1")
                .build();
        when(projectSessionRepository.findById("session-1"))
                .thenReturn(Mono.just(session));
        when(projectRepository.findById("project-1"))
                .thenReturn(Mono.just(project));
    }
}
