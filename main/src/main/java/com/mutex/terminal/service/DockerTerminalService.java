package com.mutex.terminal.service;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.CreateContainerResponse;
import com.github.dockerjava.api.command.ExecCreateCmdResponse;
import com.github.dockerjava.api.command.PullImageResultCallback;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.HostConfig;
import com.mutex.config.LocalStorageService;
import com.mutex.project.model.ProjectFile;
import com.mutex.terminal.model.TerminalSession;
import com.mutex.terminal.repository.TerminalSessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

@Service
@RequiredArgsConstructor
@Slf4j
public class DockerTerminalService {
    public final DockerClient dockerClient;
    private final TerminalSessionRepository terminalSessionRepository;
    private final LocalStorageService localStorageService;
    private final com.mutex.project.repository.ProjectSessionRepository projectSessionRepository;

    @Value("${docker.container.memory-mb:512}")
    private int memoryMb;

    @Value("${docker.container.cpu-quota:50000}")
    private long cpuQuota;

    @Value("${docker.container.idle-timeout-minutes:30}")
    private int idleTimeoutMinutes;

    public Mono<TerminalSession> createAndStartContainer(String projectId, String userId,
                                                         String dockerImage, String s3Key) {
        return Mono.fromCallable(() -> {
                    String containerName = "mutex-" + projectId.substring(0, Math.min(8, projectId.length()))
                            + "-" + System.currentTimeMillis()
                            + "-" + java.util.UUID.randomUUID().toString().substring(0, 6);
                    String image = dockerImage != null ? dockerImage : "node:20-alpine";

                    try {
                        dockerClient.inspectImageCmd(image).exec();
                    } catch (NotFoundException e) {
                        log.info("Image {} not found locally, pulling...", image);
                        try {
                            dockerClient.pullImageCmd(image).exec(new PullImageResultCallback()).awaitCompletion();
                            log.info("Successfully pulled image {}", image);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException("Interrupted while pulling image " + image, ie);
                        }
                    }

                    // Create container with resource limits
                    CreateContainerResponse container = dockerClient.createContainerCmd(image)
                            .withName(containerName)
                            .withTty(true)
                            .withStdinOpen(true)
                            .withAttachStdin(true)
                            .withAttachStdout(true)
                            .withAttachStderr(true)
                            .withWorkingDir("/workspace")
                            .withCmd("sh")
                            .withHostConfig(HostConfig.newHostConfig()
                                    .withMemory((long) memoryMb * 1024 * 1024)
                                    .withCpuQuota(cpuQuota)
                                    .withNetworkMode("none")
                                    .withAutoRemove(false))
                            .exec();

                    String containerId = container.getId();
                    log.info("Created container {} for project {}", containerId, projectId);

                    // Start the container
                    dockerClient.startContainerCmd(containerId).exec();

                    // Create workspace directory
                    execQuiet(containerId, "mkdir", "-p", "/workspace");

                    // Copy files into container from S3 zip
                    if (s3Key != null && !s3Key.isEmpty()) {
                        extractS3ZipToContainerSync(containerId, s3Key);
                    }

                    return containerId;
                })
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(containerId -> {
                    TerminalSession session = TerminalSession.builder()
                            .projectId(projectId)
                            .userId(userId)
                            .containerId(containerId)
                            .containerName("mutex-" + projectId)
                            .status("RUNNING")
                            .createdAt(LocalDateTime.now())
                            .lastActivityAt(LocalDateTime.now())
                            .build();
                    return terminalSessionRepository.save(session);
                });
    }

    public Mono<String> execCommand(String containerId, String command) {
        return Mono.fromCallable(() -> {
                    String[] cmdParts = new String[]{"sh", "-c", command};
                    ExecCreateCmdResponse execCreate = dockerClient.execCreateCmd(containerId)
                            .withAttachStdout(true)
                            .withAttachStderr(true)
                            .withCmd(cmdParts)
                            .exec();

                    AtomicReference<StringBuilder> output = new AtomicReference<>(new StringBuilder());
                    CountDownLatch latch = new CountDownLatch(1);

                    dockerClient.execStartCmd(execCreate.getId())
                            .exec(new ResultCallback.Adapter<Frame>() {
                                @Override
                                public void onNext(Frame frame) {
                                    if (frame != null && frame.getPayload() != null) {
                                        output.get().append(new String(frame.getPayload(), StandardCharsets.UTF_8));
                                    }
                                }

                                @Override
                                public void onComplete() {
                                    latch.countDown();
                                }

                                @Override
                                public void onError(Throwable throwable) {
                                    log.error("Exec error: {}", throwable.getMessage());
                                    latch.countDown();
                                }
                            });

                    latch.await(30, TimeUnit.SECONDS);
                    return output.get().toString();
                })
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(e -> Mono.just("Error executing command: " + e.getMessage()));
    }

    public Mono<Void> stopContainer(String containerId) {
        return Mono.fromRunnable(() -> {
            try {
                dockerClient.stopContainerCmd(containerId).withTimeout(5).exec();
                log.info("Stopped container {}", containerId);
            } catch (Exception e) {
                log.warn("Error stopping container {}: {}", containerId, e.getMessage());
            }
        }).subscribeOn(Schedulers.boundedElastic()).then();
    }

    public Mono<Void> removeContainer(String containerId) {
        return Mono.fromRunnable(() -> {
            try {
                dockerClient.removeContainerCmd(containerId).withForce(true).exec();
                log.info("Removed container {}", containerId);
            } catch (Exception e) {
                log.warn("Error removing container {}: {}", containerId, e.getMessage());
            }
        }).subscribeOn(Schedulers.boundedElastic()).then();
    }

    public Mono<Void> copyFilesToContainer(String containerId, List<ProjectFile> files) {
        return Mono.fromRunnable(() -> {
            if (files == null) return;
            for (ProjectFile file : files) {
                if (!file.isDirectory() && file.getContent() != null) {
                    copyFileToContainer(containerId, file);
                }
            }
        }).subscribeOn(Schedulers.boundedElastic()).then();
    }

    private void copyFileToContainer(String containerId, ProjectFile file) {
        try {
            // Ensure parent directory exists
            String dir = "/workspace";
            if (file.getPath().contains("/")) {
                dir = "/workspace/" + file.getPath().substring(0, file.getPath().lastIndexOf('/'));
            }
            execQuiet(containerId, "mkdir", "-p", dir);

            // Write file content using heredoc approach
            byte[] content = file.getContent().getBytes(StandardCharsets.UTF_8);
            String targetPath = "/workspace/" + file.getPath();
            dockerClient.copyArchiveToContainerCmd(containerId)
                    .withRemotePath("/workspace/" + (file.getPath().contains("/")
                            ? file.getPath().substring(0, file.getPath().lastIndexOf('/'))
                            : ""))
                    .withTarInputStream(createTarStream(file.getPath().contains("/")
                            ? file.getPath().substring(file.getPath().lastIndexOf('/') + 1)
                            : file.getPath(), content))
                    .exec();
        } catch (Exception e) {
            log.error("Failed to copy file {} to container {}: {}", file.getPath(), containerId, e.getMessage());
        }
    }

    private java.io.InputStream createTarStream(String filename, byte[] content) {
        try {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            org.apache.commons.compress.archivers.tar.TarArchiveOutputStream tos =
                    new org.apache.commons.compress.archivers.tar.TarArchiveOutputStream(bos);
            org.apache.commons.compress.archivers.tar.TarArchiveEntry entry =
                    new org.apache.commons.compress.archivers.tar.TarArchiveEntry(filename);
            entry.setSize(content.length);
            tos.putArchiveEntry(entry);
            tos.write(content);
            tos.closeArchiveEntry();
            tos.close();
            return new ByteArrayInputStream(bos.toByteArray());
        } catch (Exception e) {
            log.error("Failed to create tar stream: {}", e.getMessage());
            return new ByteArrayInputStream(new byte[0]);
        }
    }

    private void execQuiet(String containerId, String... cmd) {
        try {
            ExecCreateCmdResponse exec = dockerClient.execCreateCmd(containerId)
                    .withCmd(cmd).exec();
            CountDownLatch latch = new CountDownLatch(1);
            dockerClient.execStartCmd(exec.getId())
                    .exec(new ResultCallback.Adapter<Frame>() {
                        @Override
                        public void onComplete() {
                            latch.countDown();
                        }

                        @Override
                        public void onError(Throwable t) {
                            latch.countDown();
                        }
                    });
            latch.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.warn("execQuiet error: {}", e.getMessage());
        }
    }

    public Mono<Void> updateLastActivity(String sessionId) {
        return terminalSessionRepository.findById(sessionId)
                .flatMap(session -> {
                    session.setLastActivityAt(LocalDateTime.now());
                    return terminalSessionRepository.save(session);
                })
                .then();
    }

    @Scheduled(fixedRate = 300000) // Every 5 minutes
    public void cleanupIdleContainers() {
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(idleTimeoutMinutes);
        terminalSessionRepository.findByStatus("RUNNING")
                .filter(session -> session.getLastActivityAt().isBefore(cutoff))
                .flatMap(session -> {
                    log.info("Cleaning up idle container for session {}", session.getId());
                    return stopContainer(session.getContainerId())
                            .then(removeContainer(session.getContainerId()))
                            .then(Mono.fromRunnable(() -> {
                                session.setStatus("STOPPED");
                            }))
                            .then(terminalSessionRepository.save(session));
                })
                .subscribe(
                        s -> log.info("Cleaned up session {}", s.getId()),
                        e -> log.error("Cleanup error: {}", e.getMessage())
                );
    }

    public Mono<Void> updateFileInContainer(String projectId, String path, String content) {
        return terminalSessionRepository.findFirstByProjectIdAndStatusOrderByCreatedAtDesc(projectId, "RUNNING")
                .flatMap(session -> {
                    ProjectFile file = ProjectFile.builder().path(path).content(content).isDirectory(false).build();
                    return Mono.fromRunnable(() -> copyFileToContainer(session.getContainerId(), file));
                });
    }

    public Mono<String> getFileContent(String projectId, String path) {
        return terminalSessionRepository.findFirstByProjectIdAndStatusOrderByCreatedAtDesc(projectId, "RUNNING")
                .flatMap(session -> {
                    String safePath = path.replace("\"", "\\\"");
                    return execCommand(session.getContainerId(), "cat \"/workspace/" + safePath + "\"");
                });
    }

    public Mono<List<String>> getFileTree(String projectId) {
        return terminalSessionRepository.findFirstByProjectIdAndStatusOrderByCreatedAtDesc(projectId, "RUNNING")
                .flatMap(session -> execCommand(session.getContainerId(), "cd /workspace && find . -type f | sed 's|^./||'"))
                .map(output -> {
                    if (output == null || output.trim().isEmpty() || output.startsWith("Error executing command"))
                        return List.of();
                    return Arrays.stream(output.split("\n"))
                            .map(String::trim)
                            .filter(s -> !s.isEmpty())
                            .toList();
                });
    }

    public Mono<Void> syncFileUpdate(String templateId, String path, String content) {
        return projectSessionRepository.findByTemplateIdAndStatus(templateId, "ACTIVE")
                .flatMap(session -> terminalSessionRepository.findFirstByProjectIdAndStatusOrderByCreatedAtDesc(session.getId(), "RUNNING"))
                .flatMap(ts -> Mono.fromRunnable(() -> {
                            ProjectFile file = ProjectFile.builder().path(path).content(content).isDirectory(false).build();
                            copyFileToContainer(ts.getContainerId(), file);
                        }).subscribeOn(Schedulers.boundedElastic())
                        .onErrorResume(e -> {
                            log.error("Failed to sync file update to container {}: {}", ts.getContainerId(), e.getMessage());
                            return Mono.empty();
                        }))
                .then();
    }

    public Mono<Void> syncFileDelete(String templateId, String path) {
        return projectSessionRepository.findByTemplateIdAndStatus(templateId, "ACTIVE")
                .flatMap(session -> terminalSessionRepository.findFirstByProjectIdAndStatusOrderByCreatedAtDesc(session.getId(), "RUNNING"))
                .flatMap(ts -> Mono.fromCallable(() -> {
                            ExecCreateCmdResponse exec = dockerClient.execCreateCmd(ts.getContainerId())
                                    .withCmd("rm", "-rf", "/workspace/" + path)
                                    .exec();
                            dockerClient.execStartCmd(exec.getId()).start().awaitCompletion();
                            return ts;
                        }).subscribeOn(Schedulers.boundedElastic())
                        .onErrorResume(e -> {
                            log.error("Failed to sync file delete to container {}: {}", ts.getContainerId(), e.getMessage());
                            return Mono.empty();
                        }))
                .then();
    }

    public Mono<Void> extractS3ZipToContainer(String containerId, String s3Key) {
        return Mono.fromRunnable(() -> extractS3ZipToContainerSync(containerId, s3Key))
                .subscribeOn(Schedulers.boundedElastic())
                .then();
    }

    private void extractS3ZipToContainerSync(String containerId, String s3Key) {
        try {
            execQuiet(containerId, "mkdir", "-p", "/workspace");

            try (InputStream s3Stream = localStorageService.getFileStream(s3Key)) {
                byte[] zipBytes = s3Stream.readAllBytes();

                ByteArrayOutputStream tarBaos = new ByteArrayOutputStream();
                try (TarArchiveOutputStream tarOut = new TarArchiveOutputStream(tarBaos)) {
                    TarArchiveEntry tarEntry = new TarArchiveEntry("project.zip");
                    tarEntry.setSize(zipBytes.length);
                    tarOut.putArchiveEntry(tarEntry);
                    tarOut.write(zipBytes);
                    tarOut.closeArchiveEntry();
                }

                dockerClient.copyArchiveToContainerCmd(containerId)
                        .withRemotePath("/workspace")
                        .withTarInputStream(new ByteArrayInputStream(tarBaos.toByteArray()))
                        .exec();

                execQuiet(containerId, "sh", "-c", "cd /workspace && unzip -oq project.zip && rm project.zip");
                log.info("Successfully synced S3 template to container {}", containerId);
            }
        } catch (Exception e) {
            log.error("Failed to sync S3 template to container {}: {}", containerId, e.getMessage(), e);
        }
    }
}
