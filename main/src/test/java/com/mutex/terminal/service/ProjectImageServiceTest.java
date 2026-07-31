package com.mutex.terminal.service;

import com.mongodb.client.result.UpdateResult;
import com.mutex.project.model.Project;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.model.RecruiterUser;
import com.mutex.terminal.model.ProjectImage;
import com.mutex.terminal.repository.ProjectImageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProjectImageServiceTest {
    @Mock
    private ProjectImageRepository projectImageRepository;
    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private RecruiterUserRepository recruiterUserRepository;
    @Mock
    private ReactiveMongoTemplate mongoTemplate;
    @Mock
    private DockerTerminalService dockerTerminalService;

    private ProjectImageService projectImageService;
    private Project project;
    private ProjectImage previous;

    @BeforeEach
    void setUp() {
        projectImageService = new ProjectImageService(
                projectImageRepository,
                projectRepository,
                recruiterUserRepository,
                mongoTemplate,
                dockerTerminalService);
        project = Project.builder()
                .id("project-1")
                .tenantId("tenant-1")
                .ownerId("recruiter-1")
                .projectArchiveKey("projects/project-1.zip")
                .dockerFilePath("Dockerfile")
                .encryptedEnvironmentFile("encrypted-env")
                .environmentRevision("env-revision")
                .environmentConfigured(true)
                .imageStatus("READY")
                .currentImageId("old-mapping")
                .build();
        previous = ProjectImage.builder()
                .id("old-mapping")
                .tenantId("tenant-1")
                .projectId("project-1")
                .ownerId("recruiter-1")
                .imageTag("mutex-template-project-1:old")
                .dockerImageId("sha256:old")
                .status("READY")
                .active(1)
                .build();

        when(recruiterUserRepository.findById("recruiter-1"))
                .thenReturn(Mono.just(RecruiterUser.builder()
                        .id("recruiter-1")
                        .tenantId("tenant-1")
                        .build()));
        when(projectRepository.findByIdAndTenantIdAndOwnerId(
                "project-1",
                "tenant-1",
                "recruiter-1"))
                .thenReturn(Mono.just(project));
        when(mongoTemplate.updateFirst(
                any(Query.class),
                any(Update.class),
                eq(Project.class)))
                .thenReturn(Mono.just(UpdateResult.acknowledged(1, 1L, null)));
    }

    @Test
    void successfulReplacementPublishesNewMappingBeforeRetiringOldImage() {
        AtomicInteger idSequence = new AtomicInteger();
        when(projectImageRepository.save(any(ProjectImage.class)))
                .thenAnswer(invocation -> {
                    ProjectImage image = invocation.getArgument(0);
                    if (image.getId() == null) {
                        image.setId("new-mapping-" + idSequence.incrementAndGet());
                    }
                    return Mono.just(image);
                });
        when(dockerTerminalService.buildDockerImage(
                any(String.class),
                eq("projects/project-1.zip"),
                eq("Dockerfile")))
                .thenReturn(Mono.just("sha256:new"));
        when(projectImageRepository.findByIdAndTenantId(
                "old-mapping",
                "tenant-1"))
                .thenReturn(Mono.just(previous));
        when(dockerTerminalService.removeDockerImage(previous.getImageTag()))
                .thenReturn(Mono.empty());

        StepVerifier.create(projectImageService.rebuildProjectImage(
                        "project-1",
                        "recruiter-1"))
                .assertNext(image -> {
                    assertEquals("READY", image.getStatus());
                    assertEquals("sha256:new", image.getDockerImageId());
                    assertEquals("encrypted-env", image.getEncryptedEnvironmentFile());
                    assertEquals("env-revision", image.getEnvironmentRevision());
                    assertNotEquals(previous.getImageTag(), image.getImageTag());
                })
                .verifyComplete();

        assertEquals("RETIRED", previous.getStatus());
        assertEquals(0, previous.getActive());
        verify(dockerTerminalService).removeDockerImage(previous.getImageTag());
        verify(mongoTemplate, times(2))
                .updateFirst(any(Query.class), any(Update.class), eq(Project.class));
    }

    @Test
    void failedReplacementKeepsPreviousReadyImageAndRecordsFailure() {
        AtomicReference<ProjectImage> failedMapping = new AtomicReference<>();
        when(projectImageRepository.save(any(ProjectImage.class)))
                .thenAnswer(invocation -> {
                    ProjectImage image = invocation.getArgument(0);
                    if (image.getId() == null) {
                        image.setId("failed-mapping");
                    }
                    if ("FAILED".equals(image.getStatus())) {
                        failedMapping.set(image);
                    }
                    return Mono.just(image);
                });
        when(dockerTerminalService.buildDockerImage(
                any(String.class),
                eq("projects/project-1.zip"),
                eq("Dockerfile")))
                .thenReturn(Mono.error(new RuntimeException("invalid Dockerfile")));

        StepVerifier.create(projectImageService.rebuildProjectImage(
                        "project-1",
                        "recruiter-1"))
                .expectErrorMatches(error ->
                        error.getMessage().contains("could not be prepared"))
                .verify();

        assertEquals("READY", previous.getStatus());
        assertEquals(1, previous.getActive());
        assertEquals("FAILED", failedMapping.get().getStatus());
        assertEquals(0, failedMapping.get().getActive());
        verify(projectImageRepository, never())
                .findByIdAndTenantId("old-mapping", "tenant-1");
        verify(dockerTerminalService, never()).removeDockerImage(any(String.class));
    }

    @Test
    void unavailableDockerRuntimeReportsActionableFailure() {
        AtomicReference<ProjectImage> failedMapping = new AtomicReference<>();
        when(projectImageRepository.save(any(ProjectImage.class)))
                .thenAnswer(invocation -> {
                    ProjectImage image = invocation.getArgument(0);
                    if (image.getId() == null) {
                        image.setId("failed-mapping");
                    }
                    if ("FAILED".equals(image.getStatus())) {
                        failedMapping.set(image);
                    }
                    return Mono.just(image);
                });
        when(dockerTerminalService.buildDockerImage(
                any(String.class),
                eq("projects/project-1.zip"),
                eq("Dockerfile")))
                .thenReturn(Mono.error(
                        new DockerTerminalService.DockerRuntimeUnavailableException(
                                "Docker runtime is unavailable",
                                new java.io.IOException("No such file or directory"))));

        StepVerifier.create(projectImageService.rebuildProjectImage(
                        "project-1",
                        "recruiter-1"))
                .expectErrorMatches(error ->
                        error.getMessage().contains("Start Docker or OrbStack"))
                .verify();

        assertEquals(
                "Docker runtime is unavailable",
                failedMapping.get().getFailureReason());
        verify(dockerTerminalService, never()).removeDockerImage(any(String.class));
    }
}
