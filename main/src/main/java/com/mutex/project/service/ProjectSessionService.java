package com.mutex.project.service;

import com.mutex.auth.repository.PracticeUserRepository;
import com.mutex.common.exception.ApiException;
import com.mutex.project.dto.CreateProjectRequest;
import com.mutex.project.dto.FileContentRequest;
import com.mutex.project.dto.ProjectResponse;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.recruiter.repository.ProjectAccessRepository;
import com.mutex.terminal.service.DockerTerminalService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class ProjectSessionService {
    private final ProjectSessionRepository projectSessionRepository;
    private final ProjectRepository projectRepository; // The unified master projects
    private final DockerTerminalService dockerTerminalService;
    private final ProjectAccessRepository projectAccessRepository;
    private final PracticeUserRepository practiceUserRepository;

    public Mono<ProjectResponse> createProjectSession(CreateProjectRequest request, String userId, String userRole) {
        if (request.projectId() != null && !request.projectId().isEmpty()) {
            return projectRepository.findById(request.projectId())
                    .switchIfEmpty(Mono.error(ApiException.notFound("Project Template not found")))
                    .flatMap(template -> {
                        ProjectSession session = ProjectSession.builder()
                                .userId(userId)
                                .userRole(userRole)
                                .projectId(template.getId())
                                .name(request.name() != null ? request.name() : template.getName())
                                .description(request.description() != null ? request.description() : template.getDescription())
                                .projectS3Key(template.getProjectS3Key())
                                .testCases(template.getTestCases())
                                .dockerFilePath(template.getDockerFilePath())
                                .llmOptions(template.getLlmOptions())
                                .status("ACTIVE")
                                .elapsedSeconds(0)
                                .createdAt(LocalDateTime.now())
                                .updatedAt(LocalDateTime.now())
                                .build();
                        return projectSessionRepository.save(session);
                    })
                    .map(this::toResponse);
        } else {
            ProjectSession session = ProjectSession.builder()
                    .userId(userId)
                    .userRole(userRole)
                    .name(request.name())
                    .description(request.description())
                    .dockerFilePath(request.dockerFilePath() != null ? request.dockerFilePath() : "Dockerfile")
                    .status("ACTIVE")
                    .elapsedSeconds(0)
                    .createdAt(LocalDateTime.now())
                    .updatedAt(LocalDateTime.now())
                    .build();
            return projectSessionRepository.save(session).map(this::toResponse);
        }
    }

    public Flux<ProjectResponse> getUserProjectSessions(String userId) {
        return projectSessionRepository.findByUserId(userId).map(this::toResponse);
    }

    public Mono<ProjectResponse> getProjectSessionById(String id, String userId) {
        return projectSessionRepository.findById(id)
                .switchIfEmpty(Mono.error(ApiException.notFound("Project Session not found")))
                .flatMap(session -> {
                    if (!session.getUserId().equals(userId)) {
                        return Mono.error(ApiException.forbidden("Access denied"));
                    }
                    // For candidates with an active interview session, check if time has expired
                    if ("CANDIDATE".equals(session.getUserRole())
                            && session.getProjectId() != null
                            && "ACTIVE".equals(session.getStatus())) {
                        return projectAccessRepository.findByRecruiterProjectIdAndUserEmail(session.getProjectId(), userId)
                                .flatMap(access -> projectRepository.findById(session.getProjectId())
                                        .flatMap(template -> {
                                            if (access.getStartedAt() != null && template.getEstimatedMinutes() > 0) {
                                                long minutesPassed = java.time.temporal.ChronoUnit.MINUTES.between(access.getStartedAt(), java.time.LocalDateTime.now());
                                                log.info("Candidate {} time check: {}min passed of {}min allowed", userId, minutesPassed, template.getEstimatedMinutes());
                                                if (minutesPassed >= template.getEstimatedMinutes()) {
                                                    return Mono.error(ApiException.forbidden("Interview time has expired."));
                                                }
                                            }
                                            return Mono.just(session);
                                        }))
                                .defaultIfEmpty(session);
                    }
                    return Mono.just(session);
                })
                .map(this::toResponse);
    }

    public Mono<ProjectResponse> updateFileContent(String sessionId, String filePath,
                                                   FileContentRequest request, String userId) {
        return projectSessionRepository.findById(sessionId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Project Session not found")))
                .flatMap(session -> {
                    if (!session.getUserId().equals(userId)) {
                        return Mono.error(ApiException.forbidden("Access denied"));
                    }
                    String decodedPath = filePath.replace("%2F", "/");
                    return dockerTerminalService.updateFileInContainer(sessionId, decodedPath, request.content())
                            .thenReturn(toResponse(session));
                });
    }

    public Mono<String> getFileContent(String sessionId, String filePath, String userId) {
        return projectSessionRepository.findById(sessionId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Project Session not found")))
                .flatMap(session -> {
                    if (!session.getUserId().equals(userId)) {
                        return Mono.error(ApiException.forbidden("Access denied"));
                    }
                    String decodedPath = filePath.replace("%2F", "/");
                    return dockerTerminalService.getFileContent(sessionId, decodedPath);
                });
    }

    public Mono<List<String>> getFileTree(String sessionId, String userId) {
        return projectSessionRepository.findById(sessionId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Project Session not found")))
                .flatMap(session -> {
                    if (!session.getUserId().equals(userId)) {
                        return Mono.error(ApiException.forbidden("Access denied"));
                    }
                    return dockerTerminalService.getFileTree(sessionId);
                });
    }

    public Mono<ProjectResponse> submitProjectSession(String sessionId, String userId) {
        return projectSessionRepository.findById(sessionId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Project Session not found")))
                .flatMap(session -> {
                    if (!session.getUserId().equals(userId)) {
                        return Mono.error(ApiException.forbidden("Access denied"));
                    }

                    if ("PRACTICE".equals(session.getUserRole()) && session.getProjectId() != null) {
                        return practiceUserRepository.findById(userId)
                                .flatMap(user -> projectAccessRepository.findByRecruiterProjectIdAndUserEmail(session.getProjectId(), user.getEmail()))
                                .flatMap(access -> {
                                    if (access.getActive() != 1) {
                                        return Mono.error(ApiException.forbidden("contact admin ur access is revoked"));
                                    }
                                    session.setStatus("SUBMITTED");
                                    session.setSubmittedAt(LocalDateTime.now());
                                    session.setUpdatedAt(LocalDateTime.now());
                                    return projectSessionRepository.save(session);
                                });
                    }

                    session.setStatus("SUBMITTED");
                    session.setSubmittedAt(LocalDateTime.now());
                    session.setUpdatedAt(LocalDateTime.now());
                    return projectSessionRepository.save(session);
                })
                .map(this::toResponse);
    }

    public Mono<ProjectResponse> updateTimer(String sessionId, long elapsedSeconds, String userId) {
        return projectSessionRepository.findById(sessionId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Project Session not found")))
                .flatMap(session -> {
                    if (!session.getUserId().equals(userId)) {
                        return Mono.error(ApiException.forbidden("Access denied"));
                    }
                    session.setElapsedSeconds(elapsedSeconds);
                    session.setUpdatedAt(LocalDateTime.now());
                    return projectSessionRepository.save(session);
                })
                .map(this::toResponse);
    }

    private ProjectResponse toResponse(ProjectSession session) {
        java.util.List<com.mutex.project.dto.LlmOptionPublic> publicOptions = null;
        if (session.getLlmOptions() != null) {
            publicOptions = session.getLlmOptions().stream()
                .map(opt -> new com.mutex.project.dto.LlmOptionPublic(opt.getId(), opt.getProvider(), opt.getModel()))
                .toList();
        }
        
        return new ProjectResponse(
                session.getId(), session.getUserId(), session.getUserRole(),
                session.getProjectId(), session.getName(), session.getDescription(),
                session.getProjectS3Key(), session.getDockerFilePath(),
                session.getStatus(), session.getElapsedSeconds(), session.getCreatedAt(),
                session.getUpdatedAt(), session.getSubmittedAt(), publicOptions
        );
    }
}
