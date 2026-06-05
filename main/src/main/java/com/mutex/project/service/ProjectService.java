package com.mutex.project.service;

import com.mutex.common.exception.ApiException;
import com.mutex.project.dto.CreateProjectRequest;
import com.mutex.project.dto.FileContentRequest;
import com.mutex.project.dto.ProjectResponse;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectFile;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.TemplateRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import com.mutex.terminal.service.DockerTerminalService;

@Service
@RequiredArgsConstructor
@Slf4j
public class ProjectService {
    private final ProjectRepository projectRepository;
    private final TemplateRepository templateRepository;
    private final DockerTerminalService dockerTerminalService;
    private final com.mutex.recruiter.repository.RecruiterProjectRepository recruiterProjectRepository;
    private final com.mutex.recruiter.repository.ProjectAccessRepository projectAccessRepository;

    public Mono<ProjectResponse> createProject(CreateProjectRequest request, String userId, String userRole) {
        if (request.templateId() != null && !request.templateId().isEmpty()) {
            return templateRepository.findById(request.templateId())
                .map(template -> Project.builder()
                    .userId(userId)
                    .userRole(userRole)
                    .templateId(request.templateId())
                    .name(request.name() != null ? request.name() : template.getName())
                    .description(request.description() != null ? request.description() : template.getDescription())
                    .s3Key(template.getS3Key())
                    .testCases(template.getTestCases())
                    .dockerImage(template.getDockerImage())
                    .startCommand(template.getStartCommand())
                    .status("ACTIVE")
                    .elapsedSeconds(0)
                    .createdAt(LocalDateTime.now())
                    .updatedAt(LocalDateTime.now())
                    .build())
                .switchIfEmpty(recruiterProjectRepository.findById(request.templateId())
                    .map(rp -> Project.builder()
                        .userId(userId)
                        .userRole(userRole)
                        .templateId(request.templateId())
                        .name(request.name() != null ? request.name() : rp.getName())
                        .description(request.description() != null ? request.description() : rp.getDescription())
                        .s3Key(rp.getS3Key())
                        .testCases(rp.getTestCases())
                        .dockerImage(rp.getDockerImage())
                        .startCommand(rp.getStartCommand())
                        .status("ACTIVE")
                        .elapsedSeconds(0)
                        .createdAt(LocalDateTime.now())
                        .updatedAt(LocalDateTime.now())
                        .build()))
                .switchIfEmpty(Mono.error(ApiException.notFound("Template or Recruiter Project not found")))
                .flatMap(projectRepository::save)
                .map(this::toResponse);
        } else {
            Project project = Project.builder()
                .userId(userId)
                .userRole(userRole)
                .name(request.name())
                .description(request.description())
                .dockerImage(request.dockerImage() != null ? request.dockerImage() : "node:20-alpine")
                .startCommand(request.startCommand())
                .status("ACTIVE")
                .elapsedSeconds(0)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
            return projectRepository.save(project).map(this::toResponse);
        }
    }

    public Flux<ProjectResponse> getUserProjects(String userId) {
        return projectRepository.findByUserId(userId).map(this::toResponse);
    }

    public Mono<ProjectResponse> getProjectById(String id, String userId) {
        return projectRepository.findById(id)
            .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")))
            .flatMap(project -> {
                if (!project.getUserId().equals(userId)) {
                    return Mono.error(ApiException.forbidden("Access denied"));
                }
                if ("CANDIDATE".equals(project.getUserRole()) && project.getTemplateId() != null) {
                    return projectAccessRepository.findByRecruiterProjectIdAndUserEmail(project.getTemplateId(), userId)
                        .flatMap(access -> recruiterProjectRepository.findById(project.getTemplateId())
                            .flatMap(rp -> {
                                if (access.getStartedAt() != null && rp.getEstimatedMinutes() > 0) {
                                    long minutesPassed = java.time.temporal.ChronoUnit.MINUTES.between(access.getStartedAt(), LocalDateTime.now());
                                    if (minutesPassed >= rp.getEstimatedMinutes()) {
                                        return Mono.error(ApiException.forbidden("Interview time has expired."));
                                    }
                                }
                                return Mono.just(project);
                            }))
                        .defaultIfEmpty(project);
                }
                return Mono.just(project);
            })
            .map(this::toResponse);
    }

    public Mono<ProjectResponse> updateFileContent(String projectId, String filePath,
                                                    FileContentRequest request, String userId) {
        return projectRepository.findById(projectId)
            .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")))
            .flatMap(project -> {
                if (!project.getUserId().equals(userId)) {
                    return Mono.error(ApiException.forbidden("Access denied"));
                }
                String decodedPath = filePath.replace("%2F", "/");
                return dockerTerminalService.updateFileInContainer(projectId, decodedPath, request.content())
                    .thenReturn(toResponse(project));
            });
    }

    public Mono<String> getFileContent(String projectId, String filePath, String userId) {
        return projectRepository.findById(projectId)
            .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")))
            .flatMap(project -> {
                if (!project.getUserId().equals(userId)) {
                    return Mono.error(ApiException.forbidden("Access denied"));
                }
                String decodedPath = filePath.replace("%2F", "/");
                return dockerTerminalService.getFileContent(projectId, decodedPath);
            });
    }

    public Mono<List<String>> getFileTree(String projectId, String userId) {
        return projectRepository.findById(projectId)
            .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")))
            .flatMap(project -> {
                if (!project.getUserId().equals(userId)) {
                    return Mono.error(ApiException.forbidden("Access denied"));
                }
                return dockerTerminalService.getFileTree(projectId);
            });
    }

    public Mono<ProjectResponse> submitProject(String projectId, String userId) {
        return projectRepository.findById(projectId)
            .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")))
            .flatMap(project -> {
                if (!project.getUserId().equals(userId)) {
                    return Mono.error(ApiException.forbidden("Access denied"));
                }
                project.setStatus("SUBMITTED");
                project.setSubmittedAt(LocalDateTime.now());
                project.setUpdatedAt(LocalDateTime.now());
                return projectRepository.save(project);
            })
            .map(this::toResponse);
    }

    public Mono<ProjectResponse> updateTimer(String projectId, long elapsedSeconds, String userId) {
        return projectRepository.findById(projectId)
            .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")))
            .flatMap(project -> {
                if (!project.getUserId().equals(userId)) {
                    return Mono.error(ApiException.forbidden("Access denied"));
                }
                project.setElapsedSeconds(elapsedSeconds);
                project.setUpdatedAt(LocalDateTime.now());
                return projectRepository.save(project);
            })
            .map(this::toResponse);
    }

    private ProjectResponse toResponse(Project project) {
        return new ProjectResponse(
            project.getId(), project.getUserId(), project.getUserRole(),
            project.getTemplateId(), project.getName(), project.getDescription(),
            project.getS3Key(), project.getDockerImage(), project.getStartCommand(),
            project.getStatus(), project.getElapsedSeconds(), project.getCreatedAt(),
            project.getUpdatedAt(), project.getSubmittedAt()
        );
    }
}
