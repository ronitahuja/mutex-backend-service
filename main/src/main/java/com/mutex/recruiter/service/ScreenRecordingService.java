package com.mutex.recruiter.service;

import com.mutex.common.exception.ApiException;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.common.dto.PageResponse;
import com.mutex.common.pagination.PageSpec;
import com.mutex.common.pagination.ReactivePageService;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.project.service.ProjectSessionService;
import com.mutex.recruiter.model.ScreenRecording;
import com.mutex.recruiter.repository.ScreenRecordingRepository;
import com.mutex.storage.R2StorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class ScreenRecordingService {
    private final ScreenRecordingRepository screenRecordingRepository;
    private final RecruiterUserRepository recruiterUserRepository;
    private final ProjectRepository projectRepository;
    private final ProjectSessionRepository projectSessionRepository;
    private final R2StorageService r2StorageService;
    private final ReactivePageService reactivePageService;

    public Mono<ProjectSession> authorizeCandidateRecording(
            String projectSessionId,
            String projectId,
            String candidateEmail) {
        return authorizeCandidateRecording(
                projectSessionId,
                projectId,
                candidateEmail,
                null);
    }

    public Mono<ProjectSession> authorizeCandidateRecording(
            String projectSessionId,
            String projectId,
            String candidateEmail,
            String tenantId) {
        Mono<ProjectSession> sessionLookup = tenantId == null
                ? projectSessionRepository.findById(projectSessionId)
                : projectSessionRepository.findByIdAndTenantId(
                        projectSessionId,
                        tenantId);
        return sessionLookup
                .switchIfEmpty(Mono.error(ApiException.notFound(
                        "Candidate session not found")))
                .flatMap(session -> {
                    boolean ownsSession = session.getActive() == 1
                            && candidateEmail.equalsIgnoreCase(
                                    session.getCandidateEmail())
                            && projectId.equals(session.getProjectId());
                    if (!ownsSession
                            || !ProjectSessionService.isCaptureAllowedAt(
                                    session,
                                    LocalDateTime.now())) {
                        return Mono.error(ApiException.forbidden(
                                "Candidate recording session is not active"));
                    }
                    Mono<Project> projectLookup =
                            session.getTenantId() == null
                                    || session.getTenantId().isBlank()
                                    ? projectRepository.findById(projectId)
                                    : projectRepository.findByIdAndTenantId(
                                            projectId,
                                            session.getTenantId());
                    return projectLookup
                            .switchIfEmpty(Mono.error(ApiException.notFound(
                                    "Project not found")))
                            .thenReturn(session);
                });
    }

    public Mono<ScreenRecording> prepareRecording(
            String projectSessionId,
            String projectId,
            String candidateEmail) {
        return prepareRecording(
                projectSessionId,
                projectId,
                candidateEmail,
                null);
    }

    public Mono<ScreenRecording> prepareRecording(
            String projectSessionId,
            String projectId,
            String candidateEmail,
            String tenantId) {
        return authorizeCandidateRecording(
                        projectSessionId,
                        projectId,
                        candidateEmail,
                        tenantId)
                .flatMap(session -> {
                    Mono<ScreenRecording> recordingLookup =
                            session.getTenantId() == null
                                    || session.getTenantId().isBlank()
                                    ? screenRecordingRepository
                                            .findFirstByProjectSessionIdAndActiveOrderByStartedAtDesc(
                                                    projectSessionId,
                                                    1)
                                    : screenRecordingRepository
                                            .findFirstByTenantIdAndProjectSessionIdAndActiveOrderByStartedAtDesc(
                                                    session.getTenantId(),
                                                    projectSessionId,
                                                    1);
                    return recordingLookup
                        .flatMap(recording -> {
                            if ("RECORDING".equals(recording.getStatus())) {
                                return Mono.just(recording);
                            }
                            return createRecording(
                                    session,
                                    projectId,
                                    candidateEmail,
                                    resumedStorageKey(
                                            projectId,
                                            projectSessionId));
                        })
                        .switchIfEmpty(Mono.defer(() ->
                                createRecording(
                                        session,
                                        projectId,
                                        candidateEmail,
                                        storageKey(
                                                projectId,
                                                projectSessionId))));
                });
    }

    private Mono<ScreenRecording> createRecording(
            ProjectSession session,
            String projectId,
            String candidateEmail,
            String storageKey) {
        Mono<Project> projectLookup = session.getTenantId() == null
                || session.getTenantId().isBlank()
                ? projectRepository.findById(projectId)
                : projectRepository.findByIdAndTenantId(
                        projectId,
                        session.getTenantId());
        return projectLookup.flatMap(project -> screenRecordingRepository.save(
                ScreenRecording.builder()
                        .tenantId(session.getTenantId())
                        .projectSessionId(session.getId())
                        .recruiterId(project.getOwnerId())
                        .projectId(projectId)
                        .candidateEmail(normalizeEmail(candidateEmail))
                        .storageKey(storageKey)
                        .contentType("video/webm")
                        .status("RECORDING")
                        .startedAt(LocalDateTime.now())
                        .totalSizeBytes(0)
                        .build()));
    }

    public Mono<ScreenRecording> recordPersistedSize(
            String recordingId,
            int partIndex,
            long persistedBytes) {
        return recordPersistedSize(
                recordingId,
                partIndex,
                persistedBytes,
                null);
    }

    public Mono<ScreenRecording> recordPersistedSize(
            String recordingId,
            int partIndex,
            long persistedBytes,
            String tenantId) {
        Mono<ScreenRecording> lookup = tenantId == null
                ? screenRecordingRepository.findById(recordingId)
                : screenRecordingRepository.findByIdAndTenantId(
                        recordingId,
                        tenantId);
        return lookup
                .switchIfEmpty(Mono.error(ApiException.notFound(
                        "Recording not found")))
                .flatMap(recording -> {
                    if (!"RECORDING".equals(recording.getStatus())) {
                        return Mono.error(ApiException.conflict(
                                "This interview recording has already been finalized"));
                    }
                    if (partIndex < 0) {
                        return Mono.error(ApiException.badRequest(
                                "Recording part index must not be negative"));
                    }
                    recording.setTotalSizeBytes(Math.max(0, persistedBytes));
                    return screenRecordingRepository.save(recording);
                });
    }

    public Mono<ScreenRecording> completeRecording(
            String projectSessionId,
            String candidateEmail) {
        return completeRecording(
                projectSessionId,
                candidateEmail,
                null);
    }

    public Mono<ScreenRecording> completeRecording(
            String projectSessionId,
            String candidateEmail,
            String tenantId) {
        Mono<ScreenRecording> recordingLookup = tenantId == null
                || tenantId.isBlank()
                ? screenRecordingRepository
                        .findFirstByProjectSessionIdAndActiveOrderByStartedAtDesc(
                                projectSessionId,
                                1)
                : screenRecordingRepository
                        .findFirstByTenantIdAndProjectSessionIdAndActiveOrderByStartedAtDesc(
                                tenantId,
                                projectSessionId,
                                1);
        return recordingLookup
                .filter(recording -> candidateEmail.equalsIgnoreCase(
                        recording.getCandidateEmail()))
                .switchIfEmpty(Mono.error(ApiException.notFound(
                        "Active recording not found")))
                .flatMap(this::markCompleted);
    }

    public Mono<Void> completeRecordingIfPresent(
            String projectSessionId,
            String candidateEmail) {
        return completeRecordingIfPresent(
                projectSessionId,
                candidateEmail,
                null);
    }

    public Mono<Void> completeRecordingIfPresent(
            String projectSessionId,
            String candidateEmail,
            String tenantId) {
        Mono<ScreenRecording> recordingLookup = tenantId == null
                || tenantId.isBlank()
                ? screenRecordingRepository
                        .findFirstByProjectSessionIdAndActiveOrderByStartedAtDesc(
                                projectSessionId,
                                1)
                : screenRecordingRepository
                        .findFirstByTenantIdAndProjectSessionIdAndActiveOrderByStartedAtDesc(
                                tenantId,
                                projectSessionId,
                                1);
        return recordingLookup
                .filter(recording -> candidateEmail.equalsIgnoreCase(
                        recording.getCandidateEmail()))
                .flatMap(this::markCompleted)
                .then();
    }

    public Mono<ScreenRecording> getLatestCompletedRecording(
            String projectId,
            String candidateEmail,
            String recruiterId) {
        return getLatestCompletedRecording(
                projectId,
                candidateEmail,
                recruiterId,
                (String) null);
    }

    public Mono<ScreenRecording> getLatestCompletedRecording(
            String projectId,
            String candidateEmail,
            String recruiterId,
            String requestTenantId) {
        return requireRecruiterProject(
                        projectId,
                        recruiterId,
                        requestTenantId)
                .flatMap(project -> screenRecordingRepository
                        .findAllByTenantIdAndProjectIdAndCandidateEmailAndStatusAndActiveOrderByStartedAtDescIdDesc(
                                project.getTenantId(),
                                projectId,
                                normalizeEmail(candidateEmail),
                                "COMPLETED",
                                1)
                        .filter(ScreenRecordingService::hasPlayableVideo)
                        .next())
                .switchIfEmpty(Mono.error(ApiException.notFound(
                        "Recording not found")));
    }

    public Mono<ScreenRecording> requireRecruiterRecording(
            String recordingId,
            String recruiterId) {
        return requireRecruiterRecording(
                recordingId,
                recruiterId,
                null);
    }

    public Mono<ScreenRecording> requireRecruiterRecording(
            String recordingId,
            String recruiterId,
            String requestTenantId) {
        return (requestTenantId == null || requestTenantId.isBlank()
                ? recruiterUserRepository.findById(recruiterId)
                : recruiterUserRepository.findByIdAndTenantId(
                        recruiterId,
                        requestTenantId))
                .flatMap(recruiter ->
                        screenRecordingRepository.findByIdAndTenantId(
                                recordingId,
                                recruiter.getTenantId()))
                .filter(recording -> recording.getActive() == 1
                        && recruiterId.equals(recording.getRecruiterId())
                        && hasPlayableVideo(recording))
                .switchIfEmpty(Mono.error(ApiException.notFound(
                        "Recording not found")));
    }

    public Flux<ScreenRecording> getRecordingsForCandidate(
            String projectId,
            String candidateEmail,
            String recruiterId) {
        return getRecordingsForCandidate(
                projectId,
                candidateEmail,
                recruiterId,
                (String) null);
    }

    public Flux<ScreenRecording> getRecordingsForCandidate(
            String projectId,
            String candidateEmail,
            String recruiterId,
            String requestTenantId) {
        return requireRecruiterProject(
                        projectId,
                        recruiterId,
                        requestTenantId)
                .flatMapMany(project -> screenRecordingRepository
                        .findByTenantIdAndRecruiterIdAndProjectIdAndCandidateEmail(
                                project.getTenantId(),
                                recruiterId,
                                projectId,
                                normalizeEmail(candidateEmail)))
                .filter(ScreenRecordingService::hasPlayableVideo);
    }

    public Mono<PageResponse<ScreenRecording>> getRecordingsForCandidate(
            String projectId,
            String candidateEmail,
            String recruiterId,
            PageSpec pageSpec) {
        return getRecordingsForCandidate(
                projectId,
                candidateEmail,
                recruiterId,
                pageSpec,
                null);
    }

    public Mono<PageResponse<ScreenRecording>> getRecordingsForCandidate(
            String projectId,
            String candidateEmail,
            String recruiterId,
            PageSpec pageSpec,
            String requestTenantId) {
        String normalizedEmail = normalizeEmail(candidateEmail);
        Query query = new Query(new Criteria().andOperator(
                Criteria.where("active").is(1),
                Criteria.where("recruiterId").is(recruiterId),
                Criteria.where("projectId").is(projectId),
                Criteria.where("candidateEmail").is(normalizedEmail),
                Criteria.where("status").is("COMPLETED"),
                Criteria.where("storageKey").ne(null),
                Criteria.where("totalSizeBytes").gt(0)));
        return requireRecruiterProject(
                        projectId,
                        recruiterId,
                        requestTenantId)
                .switchIfEmpty(Mono.error(ApiException.notFound(
                        "Project not found")))
                .flatMap(project -> {
                    query.addCriteria(Criteria.where("tenantId")
                            .is(project.getTenantId()));
                    return reactivePageService.find(
                            query,
                            pageSpec,
                            ScreenRecording.class);
                });
    }

    private Mono<com.mutex.project.model.Project> requireRecruiterProject(
            String projectId,
            String recruiterId) {
        return requireRecruiterProject(
                projectId,
                recruiterId,
                null);
    }

    private Mono<com.mutex.project.model.Project> requireRecruiterProject(
            String projectId,
            String recruiterId,
            String requestTenantId) {
        return (requestTenantId == null || requestTenantId.isBlank()
                ? recruiterUserRepository.findById(recruiterId)
                : recruiterUserRepository.findByIdAndTenantId(
                        recruiterId,
                        requestTenantId))
                .flatMap(recruiter -> projectRepository
                        .findByIdAndTenantIdAndOwnerId(
                                projectId,
                                recruiter.getTenantId(),
                                recruiterId))
                .switchIfEmpty(Mono.error(ApiException.notFound(
                        "Project not found")));
    }

    private Mono<ScreenRecording> markCompleted(ScreenRecording recording) {
        if ("COMPLETED".equals(recording.getStatus())) {
            return Mono.just(recording);
        }
        if (recording.getStorageKey() == null
                || recording.getStorageKey().isBlank()
                || recording.getTotalSizeBytes() <= 0) {
            recording.setStatus("FAILED");
            recording.setCompletedAt(LocalDateTime.now());
            return screenRecordingRepository.save(recording)
                    .then(Mono.error(ApiException.conflict(
                            "No recorded video was received")));
        }

        return r2StorageService
                .completeRecording(recording.getStorageKey())
                .flatMap(finalSize -> {
                    if (finalSize <= 0) {
                        return Mono.error(ApiException.conflict(
                                "No recorded video was received"));
                    }
                    recording.setTotalSizeBytes(finalSize);
                    recording.setStatus("COMPLETED");
                    recording.setCompletedAt(LocalDateTime.now());
                    if (recording.getStartedAt() != null) {
                        recording.setDurationSeconds(
                                java.time.Duration.between(
                                                recording.getStartedAt(),
                                                recording.getCompletedAt())
                                        .getSeconds());
                    }
                    return screenRecordingRepository.save(recording);
                });
    }

    private static boolean hasPlayableVideo(ScreenRecording recording) {
        return recording.getStorageKey() != null
                && !recording.getStorageKey().isBlank()
                && recording.getTotalSizeBytes() > 0;
    }

    private static String storageKey(
            String projectId,
            String projectSessionId) {
        return "recordings/"
                + safeIdentifier(projectId)
                + "/"
                + safeIdentifier(projectSessionId)
                + "/screen.webm";
    }

    private static String resumedStorageKey(
            String projectId,
            String projectSessionId) {
        return "recordings/"
                + safeIdentifier(projectId)
                + "/"
                + safeIdentifier(projectSessionId)
                + "/screen-"
                + UUID.randomUUID()
                + ".webm";
    }

    private static String safeIdentifier(String value) {
        return value.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_-]", "-");
    }

    private static String normalizeEmail(String value) {
        return value.trim().toLowerCase(Locale.ROOT);
    }
}
