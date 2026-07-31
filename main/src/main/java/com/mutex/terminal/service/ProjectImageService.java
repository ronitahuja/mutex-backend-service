package com.mutex.terminal.service;

import com.mutex.common.exception.ApiException;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.project.model.Project;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.terminal.model.ProjectImage;
import com.mutex.terminal.repository.ProjectImageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Semaphore;

@Service
@RequiredArgsConstructor
@Slf4j
public class ProjectImageService {
    private static final String BUILDING = "BUILDING";
    private static final String READY = "READY";
    private static final String FAILED = "FAILED";
    private static final String RETIRED = "RETIRED";

    private final ProjectImageRepository projectImageRepository;
    private final ProjectRepository projectRepository;
    private final RecruiterUserRepository recruiterUserRepository;
    private final ReactiveMongoTemplate mongoTemplate;
    private final DockerTerminalService dockerTerminalService;
    private final ConcurrentMap<String, Semaphore> projectBuildLocks = new ConcurrentHashMap<>();

    public Mono<ProjectImage> rebuildProjectImage(String projectId, String ownerId) {
        return rebuildProjectImage(projectId, ownerId, null);
    }

    public Mono<ProjectImage> rebuildProjectImage(
            String projectId,
            String ownerId,
            String requestTenantId) {
        Semaphore lock = projectBuildLocks.computeIfAbsent(projectId, ignored -> new Semaphore(1));
        return Mono.usingWhen(
                acquire(lock),
                ignored -> (requestTenantId == null
                        || requestTenantId.isBlank()
                        ? recruiterUserRepository.findById(ownerId)
                        : recruiterUserRepository.findByIdAndTenantId(
                                ownerId,
                                requestTenantId))
                        .flatMap(recruiter ->
                                projectRepository
                                        .findByIdAndTenantIdAndOwnerId(
                                                projectId,
                                                recruiter.getTenantId(),
                                                ownerId))
                        .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")))
                        .flatMap(this::rebuildLocked),
                this::release,
                (acquired, error) -> release(acquired),
                this::release);
    }

    public Mono<ProjectImage> requireReadyImage(String projectId) {
        return projectRepository.findById(projectId)
                .flatMap(project -> requireReadyImage(
                        projectId,
                        project.getTenantId()))
                .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")));
    }

    public Mono<ProjectImage> requireReadyImage(
            String projectId,
            String tenantId) {
        return projectRepository.findByIdAndTenantId(projectId, tenantId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")))
                .flatMap(project -> {
                    if (!READY.equals(project.getImageStatus())
                            || project.getCurrentImageId() == null
                            || project.getCurrentImageId().isBlank()) {
                        return Mono.error(ApiException.conflict(
                                "The project runtime is not ready. Ask the recruiter to save the challenge again."));
                    }
                    return projectImageRepository.findByIdAndTenantId(
                                    project.getCurrentImageId(),
                                    tenantId)
                            .filter(image -> image.getActive() == 1
                                    && READY.equals(image.getStatus())
                                    && projectId.equals(image.getProjectId()))
                            .switchIfEmpty(Mono.error(ApiException.conflict(
                                    "The prepared project image is unavailable. Ask the recruiter to save the challenge again.")));
                });
    }

    private Mono<ProjectImage> rebuildLocked(Project project) {
        if (project.getProjectArchiveKey() == null || project.getProjectArchiveKey().isBlank()) {
            return Mono.error(ApiException.badRequest(
                    "Upload the project files before preparing its Docker image."));
        }

        String dockerFilePath = project.getDockerFilePath();
        if (dockerFilePath == null || dockerFilePath.isBlank()) {
            dockerFilePath = "Dockerfile";
        }

        String revision = UUID.randomUUID().toString();
        String imageTag = "mutex-template-"
                + project.getId().toLowerCase(Locale.ROOT)
                + ":build-"
                + System.currentTimeMillis()
                + "-"
                + revision.substring(0, 8);
        LocalDateTime now = LocalDateTime.now();
        ProjectImage image = ProjectImage.builder()
                .tenantId(project.getTenantId())
                .projectId(project.getId())
                .ownerId(project.getOwnerId())
                .imageTag(imageTag)
                .sourceArchiveKey(project.getProjectArchiveKey())
                .dockerFilePath(dockerFilePath)
                .revision(revision)
                .encryptedEnvironmentFile(project.getEncryptedEnvironmentFile())
                .environmentRevision(project.getEnvironmentRevision())
                .status(BUILDING)
                .createdAt(now)
                .updatedAt(now)
                .build();

        String previousImageId = project.getCurrentImageId();
        String finalDockerFilePath = dockerFilePath;
        return updateProjectImageState(
                        project.getId(),
                        project.getTenantId(),
                        BUILDING,
                        null)
                .then(projectImageRepository.save(image))
                .flatMap(saved -> dockerTerminalService.buildDockerImage(
                                saved.getImageTag(),
                                saved.getSourceArchiveKey(),
                                finalDockerFilePath)
                        .flatMap(dockerImageId -> markReady(project.getId(), saved, dockerImageId))
                        .flatMap(ready -> retirePrevious(previousImageId, ready).thenReturn(ready)))
                .onErrorResume(error -> markFailed(project.getId(), image, error)
                        .onErrorResume(markError -> {
                            log.error(
                                    "Could not persist failed image state for project {}: {}",
                                    project.getId(),
                                    markError.getMessage());
                            return Mono.empty();
                        })
                        .then(Mono.error(asBuildException(error))));
    }

    private Mono<ProjectImage> markReady(
            String projectId,
            ProjectImage image,
            String dockerImageId) {
        LocalDateTime now = LocalDateTime.now();
        image.setDockerImageId(dockerImageId);
        image.setStatus(READY);
        image.setFailureReason(null);
        image.setReadyAt(now);
        image.setUpdatedAt(now);
        return projectImageRepository.save(image)
                .flatMap(saved -> updateProjectImageState(
                                projectId,
                                saved.getTenantId(),
                                READY,
                                saved.getId())
                        .thenReturn(saved))
                .doOnSuccess(saved -> log.info(
                        "Project image ready: project={}, mapping={}, tag={}, imageId={}",
                        projectId,
                        saved.getId(),
                        saved.getImageTag(),
                        saved.getDockerImageId()));
    }

    private Mono<Void> markFailed(String projectId, ProjectImage image, Throwable error) {
        image.setActive(0);
        image.setStatus(FAILED);
        image.setFailureReason(safeFailureReason(error));
        image.setUpdatedAt(LocalDateTime.now());
        log.warn(
                "Project image build failed: project={}, mapping={}, tag={}, reason={}",
                projectId,
                image.getId(),
                image.getImageTag(),
                image.getFailureReason());
        Mono<Void> removeUnpublishedImage = image.getDockerImageId() == null
                ? Mono.empty()
                : dockerTerminalService.removeDockerImage(image.getImageTag())
                        .onErrorResume(cleanupError -> {
                            log.warn(
                                    "Could not remove unpublished image {}: {}",
                                    image.getImageTag(),
                                    cleanupError.getMessage());
                            return Mono.empty();
                        });
        return projectImageRepository.save(image)
                .then(updateProjectImageState(
                        projectId,
                        image.getTenantId(),
                        FAILED,
                        null))
                .then(removeUnpublishedImage);
    }

    private Mono<Void> retirePrevious(String previousMappingId, ProjectImage replacement) {
        if (previousMappingId == null || previousMappingId.isBlank()) {
            return Mono.empty();
        }
        if (previousMappingId.equals(replacement.getId())) {
            return Mono.empty();
        }

        return projectImageRepository.findByIdAndTenantId(
                        previousMappingId,
                        replacement.getTenantId())
                .flatMap(previous -> {
                    previous.setActive(0);
                    previous.setStatus(RETIRED);
                    previous.setRetiredAt(LocalDateTime.now());
                    previous.setUpdatedAt(LocalDateTime.now());
                    return projectImageRepository.save(previous)
                            .then(dockerTerminalService.removeDockerImage(previous.getImageTag()));
                })
                .onErrorResume(error -> {
                    log.warn(
                            "New project image is ready, but old image cleanup failed: project={}, mapping={}, reason={}",
                            replacement.getProjectId(),
                            previousMappingId,
                            error.getMessage());
                    return Mono.empty();
                });
    }

    private Mono<Void> updateProjectImageState(
            String projectId,
            String tenantId,
            String imageStatus,
            String currentImageId) {
        Update update = new Update()
                .set("imageStatus", imageStatus)
                .set("updatedAt", LocalDateTime.now());
        if (currentImageId != null) {
            update.set("currentImageId", currentImageId);
        }
        return mongoTemplate.updateFirst(
                        Query.query(Criteria.where("_id").is(projectId)
                                .and("tenantId").is(tenantId)
                                .and("active").is(1)),
                        update,
                        Project.class)
                .then();
    }

    private RuntimeException asBuildException(Throwable error) {
        if (error instanceof ApiException apiException) {
            return apiException;
        }
        if (hasCause(
                error,
                DockerTerminalService.DockerRuntimeUnavailableException.class)) {
            return ApiException.badGateway(
                    "The Docker runtime is unavailable. Start Docker or OrbStack, wait until it is running, then save the challenge again.");
        }
        return ApiException.badGateway(
                "The project Docker image could not be prepared. Check the Dockerfile and save again.");
    }

    private String safeFailureReason(Throwable error) {
        if (hasCause(
                error,
                DockerTerminalService.DockerRuntimeUnavailableException.class)) {
            return "Docker runtime is unavailable";
        }
        String message = error.getMessage();
        if (message == null || message.isBlank()) {
            return error.getClass().getSimpleName();
        }
        return message.length() > 500 ? message.substring(0, 500) : message;
    }

    private boolean hasCause(
            Throwable error,
            Class<? extends Throwable> causeType) {
        Throwable current = error;
        while (current != null) {
            if (causeType.isInstance(current)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private Mono<Semaphore> acquire(Semaphore semaphore) {
        return Mono.fromCallable(() -> {
                    semaphore.acquire();
                    return semaphore;
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    private Mono<Void> release(Semaphore semaphore) {
        return Mono.fromRunnable(semaphore::release);
    }
}
