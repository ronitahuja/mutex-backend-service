package com.mutex.project.service;

import com.mutex.common.dto.PageResponse;
import com.mutex.common.exception.ApiException;
import com.mutex.common.pagination.PageSpec;
import com.mutex.common.pagination.ReactivePageService;
import com.mutex.execution.model.ExecutionResult;
import com.mutex.project.dto.CreateProjectRequest;
import com.mutex.project.dto.FileContentRequest;
import com.mutex.project.dto.LlmOptionPublic;
import com.mutex.project.dto.ProjectResponse;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.recruiter.model.ProjectAccess;
import com.mutex.recruiter.repository.ProjectAccessRepository;
import com.mutex.recruiter.service.ScreenRecordingService;
import com.mutex.terminal.service.DockerTerminalService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.time.Duration;
import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class ProjectSessionService {
    public static final String SESSION_EXPIRED_CODE =
            "CANDIDATE_SESSION_EXPIRED";
    public static final String SESSION_SUBMITTED_CODE =
            "CANDIDATE_SESSION_SUBMITTED";
    public static final String SESSION_COMPLETED_CODE =
            "CANDIDATE_SESSION_COMPLETED";

    private final ProjectSessionRepository projectSessionRepository;
    private final ProjectRepository projectRepository;
    private final DockerTerminalService dockerTerminalService;
    private final ProjectAccessRepository projectAccessRepository;
    private final ReactiveMongoTemplate reactiveMongoTemplate;
    private final ScreenRecordingService screenRecordingService;
    private final CandidateProjectReadinessService candidateProjectReadinessService;
    private final ReactivePageService reactivePageService;

    @Scheduled(fixedDelayString = "${mutex.project-session-expiry-interval-ms:30000}")
    public void expireElapsedSessions() {
        expireElapsedSessionsAt(LocalDateTime.now())
                .filter(expiredCount -> expiredCount > 0)
                .subscribe(
                        expiredCount -> log.info(
                                "Marked {} elapsed candidate session(s) as expired",
                                expiredCount),
                        error -> log.error(
                                "Candidate-session expiry update failed: {}",
                                error.getMessage()));
    }

    Mono<Long> expireElapsedSessionsAt(LocalDateTime now) {
        Query elapsedActiveSessions = Query.query(
                Criteria.where("active").is(1)
                        .and("status").is("ACTIVE")
                        .and("expiresAt").ne(null).lte(now));
        Update markExpired = new Update()
                .set("status", "EXPIRED")
                .set("updatedAt", now);

        return reactiveMongoTemplate
                .updateMulti(elapsedActiveSessions, markExpired, ProjectSession.class)
                .map(result -> result.getModifiedCount());
    }

    public Mono<ProjectResponse> createCandidateProjectSession(
            CreateProjectRequest request, String candidateEmail, String role) {
        if (!"CANDIDATE".equals(role)) {
            return Mono.error(ApiException.forbidden("Candidate access is required"));
        }
        if (request.projectId() == null || request.projectId().isBlank()) {
            return Mono.error(ApiException.badRequest("A recruiter challenge is required"));
        }

        return requireActiveAccess(request.projectId(), candidateEmail)
                .flatMap(access -> projectRepository.findById(request.projectId())
                        .switchIfEmpty(Mono.error(ApiException.notFound("Challenge not found")))
                        .flatMap(project -> candidateProjectReadinessService
                                .requireReady(project)
                                .flatMap(readyProject -> createOrResumeSession(
                                        request,
                                        candidateEmail,
                                        access,
                                        readyProject))))
                .flatMap(this::toResponse);
    }

    public Mono<ProjectResponse> createCandidateProjectSession(
            CreateProjectRequest request,
            String candidateEmail,
            String role,
            String scopedProjectId,
            String projectAccessId) {
        return createCandidateProjectSession(
                request,
                candidateEmail,
                role,
                scopedProjectId,
                projectAccessId,
                null);
    }

    public Mono<ProjectResponse> createCandidateProjectSession(
            CreateProjectRequest request,
            String candidateEmail,
            String role,
            String scopedProjectId,
            String projectAccessId,
            String tenantId) {
        if (!"CANDIDATE".equals(role)) {
            return Mono.error(ApiException.forbidden(
                    "Candidate access is required"));
        }
        if (request.projectId() == null
                || !request.projectId().equals(scopedProjectId)) {
            return Mono.error(ApiException.forbidden(
                    "This token belongs to a different interview invitation"));
        }
        return requireExactAccess(
                        scopedProjectId,
                        candidateEmail,
                        projectAccessId,
                        tenantId)
                .flatMap(access -> projectRepository.findByIdAndTenantId(
                                scopedProjectId,
                                access.getTenantId())
                        .switchIfEmpty(Mono.error(ApiException.notFound(
                                "Challenge not found")))
                        .flatMap(project ->
                                candidateProjectReadinessService
                                        .requireReady(project)
                                        .flatMap(readyProject ->
                                                createOrResumeSession(
                                                        request,
                                                        candidateEmail,
                                                        access,
                                                        readyProject))))
                .flatMap(this::toResponse);
    }

    private Mono<ProjectSession> createOrResumeSession(
            CreateProjectRequest request, String candidateEmail, ProjectAccess access, Project project) {
        Mono<ProjectSession> existingLookup =
                project.getTenantId() == null
                        || project.getTenantId().isBlank()
                        ? projectSessionRepository
                                .findFirstByProjectIdAndCandidateEmailAndActiveOrderByCreatedAtDesc(
                                        project.getId(),
                                        candidateEmail,
                                        1)
                        : projectSessionRepository
                                .findFirstByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByCreatedAtDesc(
                                        project.getTenantId(),
                                        project.getId(),
                                        candidateEmail,
                                        1);
        return existingLookup
                .flatMap(existing -> {
                    boolean sameInvitation = access.getStartedAt().equals(existing.getAccessStartedAt());
                    if (sameInvitation) {
                        return rejectIfExpired(existing)
                                .flatMap(this::normalizeActiveStatus);
                    }

                    Mono<Void> retirePrevious = Mono.empty();
                    if ("ACTIVE".equals(existing.getStatus())) {
                        existing.setStatus("EXPIRED");
                        existing.setUpdatedAt(LocalDateTime.now());
                        retirePrevious = projectSessionRepository.save(existing).then();
                    }
                    return retirePrevious.then(createNewSession(request, candidateEmail, access, project));
                })
                .switchIfEmpty(Mono.defer(() -> createNewSession(request, candidateEmail, access, project)));
    }

    private Mono<ProjectSession> createNewSession(
            CreateProjectRequest request, String candidateEmail, ProjectAccess access, Project project) {
        LocalDateTime expiresAt = calculateExpiry(access, project);
        if (!expiresAt.isAfter(LocalDateTime.now())) {
            return Mono.error(ApiException.gone("This interview link has expired."));
        }

        ProjectSession session = ProjectSession.builder()
                .tenantId(project.getTenantId())
                .candidateEmail(candidateEmail)
                .projectId(project.getId())
                .status("ACTIVE")
                .elapsedSeconds(0)
                .accessStartedAt(access.getStartedAt())
                .expiresAt(expiresAt)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
        return projectSessionRepository.save(session);
    }

    public Flux<ProjectResponse> getUserProjectSessions(String candidateEmail) {
        return projectSessionRepository.findByCandidateEmail(candidateEmail)
                .flatMap(this::markExpiredIfNeeded)
                .flatMap(this::toResponse);
    }

    public Flux<ProjectResponse> getUserProjectSessions(
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId) {
        return requireExactAccess(
                        scopedProjectId,
                        candidateEmail,
                        projectAccessId)
                .flatMapMany(access -> projectSessionRepository
                        .findByCandidateEmail(candidateEmail)
                        .filter(session -> scopedProjectId.equals(
                                        session.getProjectId())
                                && session.getAccessStartedAt() != null
                                && session.getAccessStartedAt().equals(
                                        access.getStartedAt())))
                .flatMap(this::markExpiredIfNeeded)
                .flatMap(this::toResponse);
    }

    public Mono<PageResponse<ProjectResponse>> getUserProjectSessions(
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId,
            PageSpec pageSpec) {
        return getUserProjectSessions(
                candidateEmail,
                scopedProjectId,
                projectAccessId,
                pageSpec,
                null);
    }

    public Mono<PageResponse<ProjectResponse>> getUserProjectSessions(
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId,
            PageSpec pageSpec,
            String tenantId) {
        return requireExactAccess(
                        scopedProjectId,
                        candidateEmail,
                        projectAccessId,
                        tenantId)
                .flatMap(access -> {
                    Query query = new Query(new Criteria().andOperator(
                            Criteria.where("active").is(1),
                            Criteria.where("tenantId")
                                    .is(access.getTenantId()),
                            Criteria.where("candidateEmail")
                                    .is(candidateEmail),
                            Criteria.where("projectId")
                                    .is(scopedProjectId),
                            Criteria.where("accessStartedAt")
                                    .is(access.getStartedAt())));
                    if (!pageSpec.search().isBlank()) {
                        query.addCriteria(new Criteria().orOperator(
                                Criteria.where("name")
                                        .regex(pageSpec.searchPattern()),
                                Criteria.where("description")
                                        .regex(pageSpec.searchPattern())));
                    }
                    return reactivePageService.find(
                            query,
                            pageSpec,
                            ProjectSession.class);
                })
                .flatMap(result -> Flux.fromIterable(result.items())
                        .concatMap(this::markExpiredIfNeeded)
                        .concatMap(this::toResponse)
                        .collectList()
                        .map(result::withItems));
    }

    public Mono<Void> requireCandidateInvitation(
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId) {
        return requireExactAccess(
                scopedProjectId,
                candidateEmail,
                projectAccessId).then();
    }

    public Mono<ProjectResponse> getProjectSessionById(String id, String candidateEmail) {
        return getAuthorizedCandidateSessionMetadata(id, candidateEmail)
                .flatMap(this::toResponse);
    }

    public Mono<ProjectResponse> getProjectSessionById(
            String id,
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId,
            String tenantId) {
        return getScopedCandidateSessionMetadata(
                        id,
                        candidateEmail,
                        scopedProjectId,
                        projectAccessId,
                        tenantId)
                .flatMap(this::rejectIfExpired)
                .flatMap(this::normalizeActiveStatus)
                .flatMap(this::requireReadyProject)
                .flatMap(this::toResponse);
    }

    public Mono<ProjectResponse> updateFileContent(
            String sessionId, String filePath, FileContentRequest request, String candidateEmail) {
        String safePath = requireCandidateWorkspacePath(filePath);
        return getAuthorizedCandidateSession(sessionId, candidateEmail)
                .flatMap(session -> {
                    return dockerTerminalService.updateFileInContainer(sessionId, safePath, request.content())
                            .then(toResponse(session));
                });
    }

    public Mono<ProjectResponse> updateFileContent(
            String sessionId,
            String filePath,
            FileContentRequest request,
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId,
            String tenantId) {
        String safePath = requireCandidateWorkspacePath(filePath);
        return getAuthorizedCandidateSession(
                        sessionId,
                        candidateEmail,
                        scopedProjectId,
                        projectAccessId,
                        tenantId)
                .flatMap(session -> dockerTerminalService
                        .updateFileInContainer(
                                sessionId,
                                safePath,
                                request.content())
                        .then(toResponse(session)));
    }

    public Mono<String> getFileContent(String sessionId, String filePath, String candidateEmail) {
        String safePath = requireCandidateWorkspacePath(filePath);
        return getCandidateWorkspaceSession(sessionId, candidateEmail)
                .flatMap(session -> dockerTerminalService.getFileContent(sessionId, safePath));
    }

    public Mono<String> getFileContent(
            String sessionId,
            String filePath,
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId,
            String tenantId) {
        String safePath = requireCandidateWorkspacePath(filePath);
        return getCandidateWorkspaceSession(
                        sessionId,
                        candidateEmail,
                        scopedProjectId,
                        projectAccessId,
                        tenantId)
                .flatMap(session -> dockerTerminalService
                        .getFileContent(sessionId, safePath));
    }

    public Mono<PageResponse<String>> getFileTree(
            String sessionId,
            String candidateEmail,
            PageSpec pageSpec) {
        return getCandidateWorkspaceSession(sessionId, candidateEmail)
                .flatMap(session -> dockerTerminalService.getFileTree(
                        sessionId,
                        pageSpec));
    }

    public Mono<PageResponse<String>> getFileTree(
            String sessionId,
            String candidateEmail,
            PageSpec pageSpec,
            String scopedProjectId,
            String projectAccessId,
            String tenantId) {
        return getCandidateWorkspaceSession(
                        sessionId,
                        candidateEmail,
                        scopedProjectId,
                        projectAccessId,
                        tenantId)
                .flatMap(session -> dockerTerminalService.getFileTree(
                        sessionId,
                        pageSpec));
    }

    public Mono<ProjectResponse> submitProjectSession(String sessionId, String candidateEmail) {
        return getAuthorizedCandidateSession(sessionId, candidateEmail)
                .flatMap(session -> {
                    recordSubmission(session, null);
                    return projectSessionRepository.save(session);
                })
                .flatMap(this::toResponse);
    }

    public Mono<ProjectResponse> submitProjectSession(
            String sessionId,
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId,
            String tenantId,
            ExecutionResult result) {
        return getAuthorizedCandidateSession(
                        sessionId,
                        candidateEmail,
                        scopedProjectId,
                        projectAccessId,
                        tenantId)
                .flatMap(session -> {
                    recordSubmission(session, result);
                    return projectSessionRepository.save(session);
                })
                .flatMap(this::toResponse);
    }

    private void recordSubmission(
            ProjectSession session,
            ExecutionResult result) {
        LocalDateTime now = LocalDateTime.now();
        session.setLastSubmissionAt(now);
        session.setLastSubmissionPassedTests(
                result == null ? null : result.getPassedTests());
        session.setLastSubmissionTotalTests(
                result == null ? null : result.getTotalTests());
        LocalDateTime startedAt = session.getAccessStartedAt() == null
                ? session.getCreatedAt()
                : session.getAccessStartedAt();
        if (startedAt == null) {
            startedAt = now;
        }
        session.setLastSubmissionElapsedSeconds(Math.max(
                0,
                Duration.between(startedAt, now).getSeconds()));
        session.setUpdatedAt(now);
    }

    public Mono<ProjectResponse> finishProjectSession(
            String sessionId,
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId,
            String tenantId) {
        return getScopedCandidateSessionMetadata(
                        sessionId,
                        candidateEmail,
                        scopedProjectId,
                        projectAccessId,
                        tenantId)
                .flatMap(session -> {
                    if ("COMPLETED".equalsIgnoreCase(session.getStatus())) {
                        return Mono.just(session);
                    }
                    if (!"ACTIVE".equalsIgnoreCase(session.getStatus())
                            && !"SUBMITTED".equalsIgnoreCase(session.getStatus())) {
                        return Mono.error(ApiException.conflict(
                                "This test is no longer active."));
                    }
                    return dockerTerminalService
                            .stopCandidateSession(sessionId)
                            .then(Mono.defer(() -> {
                                LocalDateTime now = LocalDateTime.now();
                                session.setStatus("COMPLETED");
                                session.setSubmittedAt(now);
                                session.setUpdatedAt(now);
                                return projectSessionRepository.save(session);
                            }));
                })
                .flatMap(this::toResponse);
    }

    public Mono<ProjectResponse> completeTimedOutSession(
            String sessionId,
            String candidateEmail) {
        return completeTimedOutSession(
                sessionId,
                candidateEmail,
                null,
                null,
                null);
    }

    public Mono<ProjectResponse> completeTimedOutSession(
            String sessionId,
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId,
            String tenantId) {
        Mono<ProjectSession> sessionLookup;
        if (tenantId == null || tenantId.isBlank()) {
            sessionLookup = requireCandidateOwnedSession(
                            sessionId,
                            candidateEmail)
                    .flatMap(session -> requireActiveAccess(
                                    session.getProjectId(),
                                    candidateEmail)
                            .flatMap(access -> ensureExpiry(
                                    session,
                                    access)));
        } else {
            sessionLookup = getScopedCandidateSessionMetadata(
                            sessionId,
                            candidateEmail,
                            scopedProjectId,
                            projectAccessId,
                            tenantId)
                    .flatMap(session -> requireExactAccess(
                                    scopedProjectId,
                                    candidateEmail,
                                    projectAccessId,
                                    tenantId)
                            .flatMap(access -> ensureExpiry(
                                    session,
                                    access)));
        }
        return sessionLookup
                .flatMap(session -> {
                    LocalDateTime now = LocalDateTime.now();
                    if (session.getExpiresAt() == null
                            || session.getExpiresAt().isAfter(now)) {
                        return Mono.error(ApiException.conflict(
                                "The interview timer has not ended"));
                    }
                    if ("SUBMITTED".equals(session.getStatus())
                            || "COMPLETED".equals(session.getStatus())) {
                        return dockerTerminalService
                                .stopCandidateSession(sessionId)
                                .thenReturn(session);
                    }

                    Mono<Void> finalizeRecording =
                            session.getProjectId() == null
                                    ? Mono.empty()
                                    : (session.getTenantId() == null
                                            || session.getTenantId().isBlank()
                                            ? screenRecordingService
                                                    .completeRecordingIfPresent(
                                                            sessionId,
                                                            candidateEmail)
                                            : screenRecordingService
                                                    .completeRecordingIfPresent(
                                                            sessionId,
                                                            candidateEmail,
                                                            session.getTenantId()))
                                            .onErrorResume(error -> {
                                                log.warn(
                                                        "Could not finalize recording for timed-out session {}: {}",
                                                        sessionId,
                                                        error.getMessage());
                                                return Mono.empty();
                                            });

                    return finalizeRecording
                            .then(dockerTerminalService.stopCandidateSession(sessionId))
                            .then(Mono.defer(() -> {
                                LocalDateTime submittedAt = session.getExpiresAt();
                                session.setStatus("SUBMITTED");
                                session.setSubmittedAt(submittedAt);
                                session.setUpdatedAt(now);
                                if (session.getAccessStartedAt() != null) {
                                    session.setElapsedSeconds(Math.max(
                                            session.getElapsedSeconds(),
                                            Duration.between(
                                                    session.getAccessStartedAt(),
                                                    submittedAt)
                                                    .getSeconds()));
                                }
                                return projectSessionRepository.save(session);
                            }));
                })
                .flatMap(this::toResponse);
    }

    public Mono<ProjectResponse> updateTimer(String sessionId, long elapsedSeconds, String candidateEmail) {
        return getAuthorizedCandidateSession(sessionId, candidateEmail)
                .flatMap(session -> {
                    session.setElapsedSeconds(elapsedSeconds);
                    session.setUpdatedAt(LocalDateTime.now());
                    return projectSessionRepository.save(session);
                })
                .flatMap(this::toResponse);
    }

    public Mono<ProjectResponse> updateTimer(
            String sessionId,
            long elapsedSeconds,
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId,
            String tenantId) {
        return getAuthorizedCandidateSession(
                        sessionId,
                        candidateEmail,
                        scopedProjectId,
                        projectAccessId,
                        tenantId)
                .flatMap(session -> {
                    session.setElapsedSeconds(elapsedSeconds);
                    session.setUpdatedAt(LocalDateTime.now());
                    return projectSessionRepository.save(session);
                })
                .flatMap(this::toResponse);
    }

    public Mono<ProjectSession> getAuthorizedCandidateSession(String sessionId, String candidateEmail) {
        return getAuthorizedCandidateSessionMetadata(sessionId, candidateEmail)
                .flatMap(this::requireActiveSession);
    }

    public Mono<ProjectSession> getAuthorizedCandidateSession(
            String sessionId,
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId) {
        return getAuthorizedCandidateSession(
                sessionId,
                candidateEmail,
                scopedProjectId,
                projectAccessId,
                null);
    }

    public Mono<ProjectSession> getAuthorizedCandidateSession(
            String sessionId,
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId,
            String tenantId) {
        return getScopedCandidateSessionMetadata(
                        sessionId,
                        candidateEmail,
                        scopedProjectId,
                        projectAccessId,
                        tenantId)
                .flatMap(this::rejectIfExpired)
                .flatMap(this::normalizeActiveStatus)
                .flatMap(this::requireReadyProject)
                .flatMap(this::requireActiveSession);
    }

    public Mono<ProjectSession> getCandidateWorkspaceSession(
            String sessionId,
            String candidateEmail) {
        return getAuthorizedCandidateSessionMetadata(sessionId, candidateEmail)
                .flatMap(this::requireWorkspaceSession);
    }

    public Mono<ProjectSession> getCandidateWorkspaceSession(
            String sessionId,
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId,
            String tenantId) {
        return getScopedCandidateSessionMetadata(
                        sessionId,
                        candidateEmail,
                        scopedProjectId,
                        projectAccessId,
                        tenantId)
                .flatMap(this::rejectIfExpired)
                .flatMap(this::normalizeActiveStatus)
                .flatMap(this::requireReadyProject)
                .flatMap(this::requireWorkspaceSession);
    }

    public Mono<ProjectSession> getCandidateRecordingSession(
            String sessionId,
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId,
            String tenantId) {
        return getScopedCandidateSessionMetadata(
                        sessionId,
                        candidateEmail,
                        scopedProjectId,
                        projectAccessId,
                        tenantId)
                .flatMap(this::rejectIfExpired)
                .flatMap(this::requireReadyProject)
                .flatMap(this::requireCaptureSession);
    }

    public Mono<ProjectSession> getScopedCandidateSessionMetadata(
            String sessionId,
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId) {
        return getScopedCandidateSessionMetadata(
                sessionId,
                candidateEmail,
                scopedProjectId,
                projectAccessId,
                null);
    }

    public Mono<ProjectSession> getScopedCandidateSessionMetadata(
            String sessionId,
            String candidateEmail,
            String scopedProjectId,
            String projectAccessId,
            String tenantId) {
        return requireExactAccess(
                        scopedProjectId,
                        candidateEmail,
                        projectAccessId,
                        tenantId)
                .flatMap(access -> requireCandidateOwnedSession(
                                sessionId,
                                candidateEmail,
                                access.getTenantId())
                        .flatMap(session -> {
                            boolean exactInvitation =
                                    scopedProjectId.equals(
                                            session.getProjectId())
                                    && session.getAccessStartedAt() != null
                                    && session.getAccessStartedAt().equals(
                                            access.getStartedAt());
                            if (!exactInvitation) {
                                return Mono.error(ApiException.forbidden(
                                        "This session belongs to a different interview invitation"));
                            }
                            return Mono.just(session);
                        }));
    }

    private Mono<ProjectSession> getAuthorizedCandidateSessionMetadata(
            String sessionId,
            String candidateEmail) {
        return requireCandidateOwnedSession(sessionId, candidateEmail)
                .flatMap(session -> requireActiveAccess(session.getProjectId(), candidateEmail)
                        .flatMap(access -> ensureExpiry(session, access)))
                .flatMap(this::rejectIfExpired)
                .flatMap(this::normalizeActiveStatus)
                .flatMap(this::requireReadyProject);
    }

    private Mono<ProjectSession> requireReadyProject(ProjectSession session) {
        return findProjectForSession(session)
                .switchIfEmpty(Mono.error(ApiException.notFound("Challenge not found")))
                .flatMap(candidateProjectReadinessService::requireReady)
                .thenReturn(session);
    }

    public static boolean isActiveAt(ProjectSession session, LocalDateTime now) {
        return session != null
                && session.getStatus() != null
                && "ACTIVE".equalsIgnoreCase(session.getStatus().trim())
                && session.getExpiresAt() != null
                && session.getExpiresAt().isAfter(now);
    }

    public static boolean isCaptureAllowedAt(
            ProjectSession session,
            LocalDateTime now) {
        if (session == null
                || session.getActive() != 1
                || session.getStatus() == null
                || session.getExpiresAt() == null
                || !session.getExpiresAt().isAfter(now)) {
            return false;
        }
        String status = session.getStatus().trim();
        return "ACTIVE".equalsIgnoreCase(status)
                || "SUBMITTED".equalsIgnoreCase(status);
    }

    private Mono<ProjectSession> requireActiveSession(ProjectSession session) {
        if (!isActiveAt(session, LocalDateTime.now())) {
            return Mono.error(sessionUnavailableException(session));
        }
        return Mono.just(session);
    }

    private Mono<ProjectSession> requireWorkspaceSession(
            ProjectSession session) {
        if (!isCaptureAllowedAt(session, LocalDateTime.now())) {
            return Mono.error(sessionUnavailableException(session));
        }
        return Mono.just(session);
    }

    private Mono<ProjectSession> requireCaptureSession(ProjectSession session) {
        if (!isCaptureAllowedAt(session, LocalDateTime.now())) {
            return Mono.error(ApiException.gone(
                    "This interview recording session is no longer available."));
        }
        return Mono.just(session);
    }

    private Mono<ProjectSession> normalizeActiveStatus(ProjectSession session) {
        boolean nonCanonicalActive =
                "ACTIVE".equalsIgnoreCase(session.getStatus())
                && !"ACTIVE".equals(session.getStatus());
        boolean resumableLegacySubmission =
                "SUBMITTED".equalsIgnoreCase(session.getStatus())
                && session.getExpiresAt() != null
                && session.getExpiresAt().isAfter(LocalDateTime.now());
        if (!nonCanonicalActive && !resumableLegacySubmission) {
            return Mono.just(session);
        }

        session.setStatus("ACTIVE");
        session.setUpdatedAt(LocalDateTime.now());
        return projectSessionRepository.save(session);
    }

    private Mono<ProjectSession> requireCandidateOwnedSession(
            String sessionId,
            String candidateEmail) {
        return requireCandidateOwnedSession(
                sessionId,
                candidateEmail,
                null);
    }

    private Mono<ProjectSession> requireCandidateOwnedSession(
            String sessionId,
            String candidateEmail,
            String tenantId) {
        Mono<ProjectSession> lookup = tenantId == null
                ? projectSessionRepository.findById(sessionId)
                : projectSessionRepository.findByIdAndTenantId(
                        sessionId,
                        tenantId);
        return lookup
                .switchIfEmpty(Mono.error(ApiException.notFound("Candidate session not found")))
                .flatMap(session -> {
                    if (!candidateEmail.equalsIgnoreCase(
                                    session.getCandidateEmail())
                            || session.getProjectId() == null) {
                        return Mono.error(ApiException.forbidden("Access denied"));
                    }
                    return Mono.just(session);
                });
    }

    private Mono<ProjectAccess> requireActiveAccess(String projectId, String candidateEmail) {
        return projectAccessRepository
                .findAllByProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        projectId,
                        candidateEmail,
                        1)
                .next()
                .switchIfEmpty(Mono.error(ApiException.forbidden("You do not have access to this challenge")))
                .flatMap(access -> {
                    if (access.getActive() != 1) {
                        return Mono.error(ApiException.forbidden("Candidate access has been revoked"));
                    }
                    if (!access.isOtpVerified() || access.getStartedAt() == null) {
                        return Mono.error(new ApiException(
                                "Verify this interview invitation before continuing.",
                                HttpStatus.FORBIDDEN,
                                "CANDIDATE_VERIFICATION_REQUIRED"));
                    }
                    return Mono.just(access);
                });
    }

    private Mono<ProjectAccess> requireExactAccess(
            String projectId,
            String candidateEmail,
            String projectAccessId) {
        return requireExactAccess(
                projectId,
                candidateEmail,
                projectAccessId,
                null);
    }

    private Mono<ProjectAccess> requireExactAccess(
            String projectId,
            String candidateEmail,
            String projectAccessId,
            String tenantId) {
        if (projectId == null
                || projectId.isBlank()
                || projectAccessId == null
                || projectAccessId.isBlank()) {
            return Mono.error(ApiException.forbidden(
                    "Candidate invitation scope is incomplete"));
        }
        Mono<ProjectAccess> lookup = tenantId == null
                ? projectAccessRepository.findById(projectAccessId)
                : projectAccessRepository.findByIdAndTenantId(
                        projectAccessId,
                        tenantId);
        return lookup
                .filter(access -> access.getActive() == 1
                        && access.isOtpVerified()
                        && access.getStartedAt() != null
                        && projectId.equals(access.getProjectId())
                        && candidateEmail.equalsIgnoreCase(
                                access.getCandidateEmail()))
                .switchIfEmpty(Mono.error(ApiException.forbidden(
                        "Candidate invitation is no longer active")));
    }

    private Mono<ProjectSession> ensureExpiry(ProjectSession session, ProjectAccess access) {
        if (session.getAccessStartedAt() != null) {
            if (!session.getAccessStartedAt().equals(access.getStartedAt())) {
                return Mono.error(ApiException.forbidden("This session belongs to an earlier interview invitation"));
            }
            if (session.getExpiresAt() != null) {
                return Mono.just(session);
            }
        }

        return findProjectForSession(session)
                .switchIfEmpty(Mono.error(ApiException.notFound("Challenge not found")))
                .flatMap(project -> {
                    LocalDateTime expectedExpiry = calculateExpiry(access, project);
                    if (session.getExpiresAt() != null && !expectedExpiry.equals(session.getExpiresAt())) {
                        return Mono.error(ApiException.forbidden("This session belongs to an earlier interview invitation"));
                    }
                    session.setAccessStartedAt(access.getStartedAt());
                    session.setExpiresAt(expectedExpiry);
                    session.setUpdatedAt(LocalDateTime.now());
                    return projectSessionRepository.save(session);
                });
    }

    private Mono<Project> findProjectForSession(ProjectSession session) {
        return session.getTenantId() == null
                || session.getTenantId().isBlank()
                ? projectRepository.findById(session.getProjectId())
                : projectRepository.findByIdAndTenantId(
                        session.getProjectId(),
                        session.getTenantId());
    }

    private LocalDateTime calculateExpiry(ProjectAccess access, Project project) {
        if (project.getEstimatedMinutes() <= 0) {
            throw ApiException.badRequest("Recruiter challenge duration must be at least one minute");
        }
        return access.getStartedAt().plusMinutes(project.getEstimatedMinutes());
    }

    private Mono<ProjectSession> rejectIfExpired(ProjectSession session) {
        if ("SUBMITTED".equals(session.getStatus())
                || "COMPLETED".equals(session.getStatus())) {
            return Mono.just(session);
        }
        if (session.getExpiresAt() != null && !session.getExpiresAt().isAfter(LocalDateTime.now())) {
            session.setStatus("EXPIRED");
            session.setUpdatedAt(LocalDateTime.now());
            return projectSessionRepository.save(session)
                    .then(Mono.error(new ApiException(
                            "This interview link has expired.",
                            HttpStatus.GONE,
                            SESSION_EXPIRED_CODE)));
        }
        return Mono.just(session);
    }

    private ApiException sessionUnavailableException(
            ProjectSession session) {
        String status = session == null || session.getStatus() == null
                ? ""
                : session.getStatus().trim();
        if ("SUBMITTED".equalsIgnoreCase(status)) {
            return new ApiException(
                    "This assessment has been submitted and is available for review only.",
                    HttpStatus.GONE,
                    SESSION_SUBMITTED_CODE);
        }
        if ("COMPLETED".equalsIgnoreCase(status)) {
            return new ApiException(
                    "This assessment has already been completed.",
                    HttpStatus.GONE,
                    SESSION_COMPLETED_CODE);
        }
        if ("EXPIRED".equalsIgnoreCase(status)
                || session == null
                || session.getExpiresAt() == null
                || !session.getExpiresAt().isAfter(LocalDateTime.now())) {
            return new ApiException(
                    "The allotted interview time has ended.",
                    HttpStatus.GONE,
                    SESSION_EXPIRED_CODE);
        }
        return ApiException.gone(
                "This interview session is no longer active.");
    }

    private Mono<ProjectSession> markExpiredIfNeeded(ProjectSession session) {
        if ("ACTIVE".equals(session.getStatus())
                && session.getExpiresAt() != null
                && !session.getExpiresAt().isAfter(LocalDateTime.now())) {
            session.setStatus("EXPIRED");
            session.setUpdatedAt(LocalDateTime.now());
            return projectSessionRepository.save(session);
        }
        return Mono.just(session);
    }

    static String requireSafeWorkspacePath(String path) {
        if (path == null
                || path.isBlank()
                || path.indexOf('\0') >= 0
                || path.contains("\\")
                || path.startsWith("/")) {
            throw ApiException.badRequest("Invalid project file path");
        }
        boolean unsafeSegment = java.util.Arrays.stream(path.split("/", -1))
                .anyMatch(segment -> segment.isBlank()
                        || ".".equals(segment)
                        || "..".equals(segment));
        if (unsafeSegment) {
            throw ApiException.badRequest("Invalid project file path");
        }
        return path;
    }

    static String requireCandidateWorkspacePath(String path) {
        String safePath = requireSafeWorkspacePath(path);
        if (DockerTerminalService.isCandidateHiddenWorkspacePath(safePath)) {
            throw ApiException.notFound("Project file not found");
        }
        return safePath;
    }

    private Mono<ProjectResponse> toResponse(ProjectSession session) {
        return findProjectForSession(session)
                .switchIfEmpty(Mono.error(ApiException.notFound("Challenge not found")))
                .map(project -> toResponse(session, project));
    }

    private ProjectResponse toResponse(ProjectSession session, Project project) {
        List<LlmOptionPublic> publicOptions = null;
        if (project.getLlmOptions() != null) {
            publicOptions = project.getLlmOptions().stream()
                    .map(option -> new LlmOptionPublic(
                            option.getId(),
                            option.getProvider(),
                            option.getModel(),
                            option.getCapabilities(),
                            option.getInputTokenLimit(),
                            option.getOutputTokenLimit()))
                    .toList();
        }

        long remainingSeconds = 0;
        if (session.getExpiresAt() != null) {
            long remainingMillis = Duration.between(
                    LocalDateTime.now(),
                    session.getExpiresAt())
                    .toMillis();
            remainingSeconds = Math.max(
                    0,
                    Math.floorDiv(remainingMillis + 999, 1000));
        }
        return new ProjectResponse(
                session.getId(), session.getCandidateEmail(), "CANDIDATE",
                session.getProjectId(), project.getName(), project.getDescription(),
                project.getProjectArchiveKey(), project.getDockerFilePath(),
                session.getStatus(), session.getElapsedSeconds(), session.getCreatedAt(),
                session.getUpdatedAt(), session.getSubmittedAt(), session.getExpiresAt(),
                remainingSeconds, publicOptions
        );
    }
}
