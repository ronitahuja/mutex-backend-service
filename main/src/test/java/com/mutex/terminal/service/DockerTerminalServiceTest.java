package com.mutex.terminal.service;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.command.CreateContainerResponse;
import com.github.dockerjava.api.command.InspectImageCmd;
import com.github.dockerjava.api.command.InspectImageResponse;
import com.github.dockerjava.api.command.PingCmd;
import com.github.dockerjava.api.command.RemoveContainerCmd;
import com.github.dockerjava.api.command.StartContainerCmd;
import com.github.dockerjava.api.command.StopContainerCmd;
import com.mutex.storage.R2StorageService;
import com.mutex.project.service.ProjectEnvironmentService;
import com.mutex.terminal.model.ProjectImage;
import com.mutex.terminal.model.TerminalSession;
import com.mutex.terminal.repository.TerminalSessionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DockerTerminalServiceTest {

    @Mock
    private DockerClient dockerClient;
    @Mock
    private R2StorageService r2StorageService;
    @Mock
    private TerminalSessionRepository terminalSessionRepository;
    @Mock
    private ProjectEnvironmentService projectEnvironmentService;

    @InjectMocks
    private DockerTerminalService dockerTerminalService;

    @Test
    void buildImageIdentifiesUnavailableDockerBeforeReadingArchive() {
        PingCmd pingCmd = org.mockito.Mockito.mock(PingCmd.class);
        when(dockerClient.pingCmd()).thenReturn(pingCmd);
        when(pingCmd.exec()).thenThrow(new RuntimeException("socket unavailable"));

        StepVerifier.create(dockerTerminalService.buildDockerImage(
                        "mutex-template-project-1:test",
                        "projects/project-1.zip",
                        "Dockerfile"))
                .expectError(DockerTerminalService.DockerRuntimeUnavailableException.class)
                .verify();

        verify(r2StorageService, never()).getFileStream(anyString());
    }

    @Test
    void preparedDockerfileKeepsRecruiterUserAndAddsEditableWorkspace() {
        String recruiterDockerfile = """
                FROM python:3.11-slim
                WORKDIR /app
                COPY learn.py .
                USER appuser
                CMD ["python", "learn.py"]
                """;

        String prepared = DockerTerminalService.runtimeDockerfileFor(recruiterDockerfile);

        org.junit.jupiter.api.Assertions.assertTrue(prepared.contains("COPY . /workspace"));
        org.junit.jupiter.api.Assertions.assertTrue(
                prepared.contains("rm -f /workspace/.mutex-runtime.Dockerfile"));
        org.junit.jupiter.api.Assertions.assertTrue(prepared.contains("chmod -R a+rwX /workspace"));
        org.junit.jupiter.api.Assertions.assertTrue(prepared.contains("WORKDIR /workspace"));
        org.junit.jupiter.api.Assertions.assertTrue(prepared.stripTrailing().endsWith("USER appuser"));
    }

    @Test
    void candidateWorkspaceHidesRuntimeAndEnvironmentFiles() {
        org.junit.jupiter.api.Assertions.assertTrue(
                DockerTerminalService.isCandidateHiddenWorkspacePath(
                        ".mutex-runtime.Dockerfile"));
        org.junit.jupiter.api.Assertions.assertTrue(
                DockerTerminalService.isCandidateHiddenWorkspacePath(".env"));
        org.junit.jupiter.api.Assertions.assertTrue(
                DockerTerminalService.isCandidateHiddenWorkspacePath("config/.env.local"));
        org.junit.jupiter.api.Assertions.assertTrue(
                DockerTerminalService.isCandidateHiddenWorkspacePath("config/production.env"));
        org.junit.jupiter.api.Assertions.assertFalse(
                DockerTerminalService.isCandidateHiddenWorkspacePath("src/main.ts"));
    }

    @Test
    void buildContextRejectsSecretsButAllowsPlaceholderEnvExample() {
        org.junit.jupiter.api.Assertions.assertTrue(
                DockerTerminalService.isForbiddenBuildContextPath(".env"));
        org.junit.jupiter.api.Assertions.assertTrue(
                DockerTerminalService.isForbiddenBuildContextPath("config/.env.local"));
        org.junit.jupiter.api.Assertions.assertTrue(
                DockerTerminalService.isForbiddenBuildContextPath("config/production.env"));
        org.junit.jupiter.api.Assertions.assertTrue(
                DockerTerminalService.isForbiddenBuildContextPath("certs/private.key"));
        org.junit.jupiter.api.Assertions.assertFalse(
                DockerTerminalService.isForbiddenBuildContextPath(".env.example"));
    }

    @Test
    void candidateContainerUsesReadyImageWithoutBuildingOrCopyingAtJoinTime() {
        ProjectImage image = ProjectImage.builder()
                .id("image-map-1")
                .tenantId("tenant-1")
                .projectId("project-1")
                .imageTag("mutex-template-project-1:build-1")
                .status("READY")
                .active(1)
                .encryptedEnvironmentFile("encrypted-env")
                .build();
        when(projectEnvironmentService.resolveDockerEnvironment("encrypted-env"))
                .thenReturn(java.util.List.of(
                        "DATABASE_URL=mongodb://runtime",
                        "API_TOKEN=secret"));

        InspectImageCmd inspectImageCmd = org.mockito.Mockito.mock(InspectImageCmd.class);
        when(dockerClient.inspectImageCmd(image.getImageTag())).thenReturn(inspectImageCmd);
        when(inspectImageCmd.exec()).thenReturn(new InspectImageResponse());

        CreateContainerCmd createCmd = org.mockito.Mockito.mock(CreateContainerCmd.class);
        when(dockerClient.createContainerCmd(image.getImageTag())).thenReturn(createCmd);
        when(createCmd.withName(anyString())).thenReturn(createCmd);
        when(createCmd.withTty(anyBoolean())).thenReturn(createCmd);
        when(createCmd.withStdinOpen(anyBoolean())).thenReturn(createCmd);
        when(createCmd.withAttachStdin(anyBoolean())).thenReturn(createCmd);
        when(createCmd.withAttachStdout(anyBoolean())).thenReturn(createCmd);
        when(createCmd.withAttachStderr(anyBoolean())).thenReturn(createCmd);
        when(createCmd.withWorkingDir(anyString())).thenReturn(createCmd);
        when(createCmd.withExposedPorts(any(com.github.dockerjava.api.model.ExposedPort[].class)))
                .thenReturn(createCmd);
        when(createCmd.withHostConfig(any())).thenReturn(createCmd);
        when(createCmd.withEnv(any(java.util.List.class))).thenReturn(createCmd);
        when(createCmd.withEntrypoint(any(String[].class))).thenReturn(createCmd);
        when(createCmd.withCmd(any(String[].class))).thenReturn(createCmd);

        CreateContainerResponse createResponse =
                org.mockito.Mockito.mock(CreateContainerResponse.class);
        when(createResponse.getId()).thenReturn("container-1");
        when(createCmd.exec()).thenReturn(createResponse);

        StartContainerCmd startContainerCmd =
                org.mockito.Mockito.mock(StartContainerCmd.class);
        when(dockerClient.startContainerCmd("container-1")).thenReturn(startContainerCmd);
        when(terminalSessionRepository
                .findFirstByTenantIdAndProjectSessionIdAndStatusOrderByCreatedAtDesc(
                        "tenant-1",
                        "candidate-session",
                        "RUNNING"))
                .thenReturn(Mono.empty());
        when(terminalSessionRepository.save(any(TerminalSession.class)))
                .thenAnswer(invocation -> {
                    TerminalSession session = invocation.getArgument(0);
                    session.setId("terminal-1");
                    return Mono.just(session);
                });

        StepVerifier.create(dockerTerminalService.getOrCreateCandidateContainer(
                        "candidate-session",
                        "candidate@example.com",
                        image,
                        LocalDateTime.now().plusHours(1)))
                .assertNext(session -> {
                    org.junit.jupiter.api.Assertions.assertEquals(
                            "image-map-1",
                            session.getProjectImageId());
                    org.junit.jupiter.api.Assertions.assertEquals(
                            image.getImageTag(),
                            session.getImageReference());
                    org.junit.jupiter.api.Assertions.assertEquals(
                            "container-1",
                            session.getContainerId());
                })
                .verifyComplete();

        verify(dockerClient, never()).buildImageCmd(any(java.io.File.class));
        verify(dockerClient, never()).copyArchiveToContainerCmd(anyString());
        verify(dockerClient, times(1)).createContainerCmd(image.getImageTag());
        verify(createCmd).withEnv(java.util.List.of(
                "DATABASE_URL=mongodb://runtime",
                "API_TOKEN=secret"));
    }

    @Test
    void simultaneousConnectionsReuseOneContainerForTheCandidateSession() {
        ProjectImage image = ProjectImage.builder()
                .id("image-map-1")
                .tenantId("tenant-1")
                .projectId("project-1")
                .imageTag("mutex-template-project-1:build-1")
                .status("READY")
                .active(1)
                .build();
        when(projectEnvironmentService.resolveDockerEnvironment(null))
                .thenReturn(java.util.List.of());

        InspectImageCmd inspectImageCmd = org.mockito.Mockito.mock(InspectImageCmd.class);
        when(dockerClient.inspectImageCmd(image.getImageTag())).thenReturn(inspectImageCmd);
        when(inspectImageCmd.exec()).thenReturn(new InspectImageResponse());

        CreateContainerCmd createCmd = org.mockito.Mockito.mock(CreateContainerCmd.class);
        when(dockerClient.createContainerCmd(image.getImageTag())).thenReturn(createCmd);
        when(createCmd.withName(anyString())).thenReturn(createCmd);
        when(createCmd.withTty(anyBoolean())).thenReturn(createCmd);
        when(createCmd.withStdinOpen(anyBoolean())).thenReturn(createCmd);
        when(createCmd.withAttachStdin(anyBoolean())).thenReturn(createCmd);
        when(createCmd.withAttachStdout(anyBoolean())).thenReturn(createCmd);
        when(createCmd.withAttachStderr(anyBoolean())).thenReturn(createCmd);
        when(createCmd.withWorkingDir(anyString())).thenReturn(createCmd);
        when(createCmd.withExposedPorts(any(com.github.dockerjava.api.model.ExposedPort[].class)))
                .thenReturn(createCmd);
        when(createCmd.withHostConfig(any())).thenReturn(createCmd);
        when(createCmd.withEntrypoint(any(String[].class))).thenReturn(createCmd);
        when(createCmd.withCmd(any(String[].class))).thenReturn(createCmd);
        CreateContainerResponse createResponse =
                org.mockito.Mockito.mock(CreateContainerResponse.class);
        when(createResponse.getId()).thenReturn("container-1");
        when(createCmd.exec()).thenReturn(createResponse);
        when(dockerClient.startContainerCmd("container-1"))
                .thenReturn(org.mockito.Mockito.mock(StartContainerCmd.class));

        when(terminalSessionRepository
                .findFirstByTenantIdAndProjectSessionIdAndStatusOrderByCreatedAtDesc(
                        "tenant-1",
                        "candidate-session",
                        "RUNNING"))
                .thenReturn(Mono.empty());
        when(terminalSessionRepository.save(any(TerminalSession.class)))
                .thenAnswer(invocation -> {
                    TerminalSession saved = invocation.getArgument(0);
                    saved.setId("terminal-1");
                    return Mono.just(saved);
                });

        LocalDateTime expiresAt = LocalDateTime.now().plusHours(1);
        Mono<TerminalSession> first = dockerTerminalService.getOrCreateCandidateContainer(
                "candidate-session",
                "candidate@example.com",
                image,
                expiresAt);
        Mono<TerminalSession> second = dockerTerminalService.getOrCreateCandidateContainer(
                "candidate-session",
                "candidate@example.com",
                image,
                expiresAt);

        StepVerifier.create(Mono.zip(first, second))
                .assertNext(pair -> assertEquals(
                        pair.getT1().getContainerId(),
                        pair.getT2().getContainerId()))
                .verifyComplete();

        verify(dockerClient, times(1)).createContainerCmd(image.getImageTag());
        verify(terminalSessionRepository, times(1))
                .findFirstByTenantIdAndProjectSessionIdAndStatusOrderByCreatedAtDesc(
                        "tenant-1",
                        "candidate-session",
                        "RUNNING");
        verify(terminalSessionRepository, times(1)).save(any(TerminalSession.class));
    }

    @Test
    void stopsAndRemovesEveryRunningContainerForCandidateSession() {
        TerminalSession running = TerminalSession.builder()
                .id("terminal-1")
                .projectSessionId("candidate-session")
                .containerId("container-1")
                .status("RUNNING")
                .build();
        when(terminalSessionRepository.findByProjectSessionIdAndStatus(
                "candidate-session",
                "RUNNING"))
                .thenReturn(Flux.just(running));

        StopContainerCmd stopCmd = org.mockito.Mockito.mock(StopContainerCmd.class);
        when(dockerClient.stopContainerCmd("container-1")).thenReturn(stopCmd);
        when(stopCmd.withTimeout(5)).thenReturn(stopCmd);

        RemoveContainerCmd removeCmd =
                org.mockito.Mockito.mock(RemoveContainerCmd.class);
        when(dockerClient.removeContainerCmd("container-1")).thenReturn(removeCmd);
        when(removeCmd.withForce(true)).thenReturn(removeCmd);

        when(terminalSessionRepository.save(running)).thenReturn(Mono.just(running));

        StepVerifier.create(dockerTerminalService.stopCandidateSession(
                        "candidate-session"))
                .verifyComplete();

        assertEquals("STOPPED", running.getStatus());
        verify(stopCmd).exec();
        verify(removeCmd).exec();
        verify(terminalSessionRepository).save(running);
    }
}
