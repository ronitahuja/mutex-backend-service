package com.mutex.terminal.service;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.CreateContainerResponse;
import com.github.dockerjava.api.command.ExecCreateCmdResponse;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.Ports.Binding;
import com.github.dockerjava.api.model.PortBinding;
import com.mutex.common.dto.PageResponse;
import com.mutex.common.exception.ApiException;
import com.mutex.common.pagination.PageSpec;
import com.mutex.storage.R2StorageService;
import com.mutex.project.model.ProjectFile;
import com.mutex.project.service.ProjectEnvironmentService;
import com.mutex.terminal.model.ProjectImage;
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
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

@Service
@RequiredArgsConstructor
@Slf4j
public class DockerTerminalService {
    private static final int MAX_BUILD_ARCHIVE_ENTRIES = 10_000;
    private static final long MAX_BUILD_ARCHIVE_BYTES = 512L * 1024 * 1024;
    private static final int MAX_VISIBLE_WORKSPACE_FILES = 5_000;

    public final DockerClient dockerClient;
    private final TerminalSessionRepository terminalSessionRepository;
    private final R2StorageService r2StorageService;
    private final com.mutex.project.repository.ProjectSessionRepository projectSessionRepository;
    private final com.mutex.project.repository.ProjectRepository projectRepository;
    private final com.mutex.recruiter.repository.ProjectAccessRepository projectAccessRepository;
    private final ProjectEnvironmentService projectEnvironmentService;
    private final ConcurrentMap<String, Mono<TerminalSession>> containerProvisioningOperations =
            new ConcurrentHashMap<>();

    @Value("${docker.container.memory-mb:512}")
    private int memoryMb;

    @Value("${docker.container.cpu-quota:50000}")
    private long cpuQuota;

    public Mono<TerminalSession> getOrCreateCandidateContainer(
            String sessionId,
            String userId,
            ProjectImage projectImage,
            LocalDateTime expiresAt) {
        if (expiresAt == null || !expiresAt.isAfter(LocalDateTime.now())) {
            return Mono.error(ApiException.forbidden("Challenge time has ended"));
        }
        return containerProvisioningOperations.computeIfAbsent(
                sessionId,
                ignored -> Mono.defer(() -> terminalSessionRepository
                        .findFirstByTenantIdAndProjectSessionIdAndStatusOrderByCreatedAtDesc(
                                projectImage.getTenantId(),
                                sessionId,
                                "RUNNING")
                        .flatMap(existing -> alignExpiry(existing, expiresAt))
                        .switchIfEmpty(createPreparedContainer(
                                sessionId,
                                userId,
                                projectImage,
                                expiresAt,
                                true)))
                        .doFinally(signal -> containerProvisioningOperations.remove(sessionId))
                        .cache());
    }

    private Mono<TerminalSession> createPreparedContainer(
            String sessionId,
            String userId,
            ProjectImage projectImage,
            LocalDateTime expiresAt,
            boolean interactiveKeepAlive) {
        if (projectImage == null
                || projectImage.getTenantId() == null
                || projectImage.getTenantId().isBlank()
                || projectImage.getImageTag() == null
                || projectImage.getImageTag().isBlank()
                || !"READY".equals(projectImage.getStatus())
                || projectImage.getActive() != 1) {
            return Mono.error(ApiException.conflict(
                    "The prepared project image is unavailable. Ask the recruiter to save the challenge again."));
        }

        return Mono.fromCallable(() -> {
                    String safeSessionId = sessionId
                            .toLowerCase(Locale.ROOT)
                            .replaceAll("[^a-z0-9_.-]", "-");
                    String containerName = "mutex-"
                            + safeSessionId.substring(0, Math.min(20, safeSessionId.length()))
                            + "-" + System.currentTimeMillis()
                            + "-" + UUID.randomUUID().toString().substring(0, 6);
                    String image = projectImage.getImageTag();
                    List<String> environment = projectEnvironmentService.resolveDockerEnvironment(
                            projectImage.getEncryptedEnvironmentFile());

                    try {
                        dockerClient.inspectImageCmd(image).exec();
                    } catch (NotFoundException e) {
                        throw ApiException.conflict(
                                "The prepared project image is missing from Docker. Ask the recruiter to save the challenge again.");
                    }

                    var createContainer = dockerClient.createContainerCmd(image)
                            .withName(containerName)
                            .withTty(true)
                            .withStdinOpen(true)
                            .withAttachStdin(true)
                            .withAttachStdout(true)
                            .withAttachStderr(true)
                            .withWorkingDir("/workspace")
                            .withExposedPorts(ExposedPort.tcp(3000), ExposedPort.tcp(5173), ExposedPort.tcp(8080), ExposedPort.tcp(4200))
                            .withHostConfig(HostConfig.newHostConfig()
                                    .withMemory((long) memoryMb * 1024 * 1024)
                                    .withCpuQuota(cpuQuota)
                                    .withNetworkMode("bridge")
                                    .withAutoRemove(false)
                                    .withPortBindings(
                                            new PortBinding(Binding.empty(), ExposedPort.tcp(3000)),
                                            new PortBinding(Binding.empty(), ExposedPort.tcp(5173)),
                                            new PortBinding(Binding.empty(), ExposedPort.tcp(8080)),
                                            new PortBinding(Binding.empty(), ExposedPort.tcp(4200))
                                    ));
                    if (!environment.isEmpty()) {
                        createContainer.withEnv(environment);
                    }
                    if (interactiveKeepAlive) {
                        createContainer
                                .withEntrypoint("sh")
                                .withCmd(
                                        "-c",
                                        "rm -f /workspace/.mutex-runtime.Dockerfile; while :; do sleep 3600; done");
                    }
                    CreateContainerResponse container = createContainer.exec();

                    String containerId = container.getId();
                    try {
                        dockerClient.startContainerCmd(containerId).exec();
                    } catch (RuntimeException error) {
                        try {
                            dockerClient.removeContainerCmd(containerId).withForce(true).exec();
                        } catch (RuntimeException cleanupError) {
                            log.warn(
                                    "Could not remove container {} after start failure: {}",
                                    containerId,
                                    cleanupError.getMessage());
                        }
                        throw error;
                    }
                    log.info(
                            "Created isolated container {} from image mapping {} for candidate session {}",
                            containerId,
                            projectImage.getId(),
                            sessionId);
                    return new CreatedContainer(containerId, containerName);
                })
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(created -> {
                    TerminalSession session = TerminalSession.builder()
                            .tenantId(projectImage.getTenantId())
                            .projectSessionId(sessionId)
                            .candidateEmail(userId)
                            .containerId(created.id())
                            .containerName(created.name())
                            .projectImageId(projectImage.getId())
                            .imageReference(projectImage.getImageTag())
                            .status("RUNNING")
                            .createdAt(LocalDateTime.now())
                            .expiresAt(expiresAt)
                            .build();
                    return terminalSessionRepository.save(session)
                            .doOnSuccess(this::scheduleExactExpiry)
                            .onErrorResume(error -> stopContainer(created.id())
                                    .then(removeContainer(created.id()))
                                    .then(Mono.error(error)));
                });
    }

    private void scheduleExactExpiry(TerminalSession session) {
        if (session == null || session.getExpiresAt() == null || session.getId() == null) {
            return;
        }
        Duration delay = Duration.between(LocalDateTime.now(), session.getExpiresAt());
        if (delay.isNegative()) {
            delay = Duration.ZERO;
        }
        Mono.delay(delay)
                .flatMap(ignored -> expireTerminalSession(session.getId()))
                .subscribe(
                        ignored -> {
                        },
                        error -> log.warn(
                                "Exact container expiry failed for terminal session {}: {}",
                                session.getId(),
                                error.getMessage()));
    }

    private Mono<Void> expireTerminalSession(String terminalSessionId) {
        LocalDateTime now = LocalDateTime.now();
        return terminalSessionRepository.findById(terminalSessionId)
                .filter(session -> "RUNNING".equals(session.getStatus())
                        && session.getExpiresAt() != null
                        && !session.getExpiresAt().isAfter(now))
                .flatMap(session -> stopContainer(session.getContainerId())
                        .then(removeContainer(session.getContainerId()))
                        .then(Mono.fromRunnable(() -> session.setStatus("STOPPED")))
                        .then(terminalSessionRepository.save(session)))
                .then();
    }

    public Mono<Void> stopCandidateSession(String sessionId) {
        containerProvisioningOperations.remove(sessionId);
        return terminalSessionRepository
                .findByProjectSessionIdAndStatus(sessionId, "RUNNING")
                .concatMap(session -> stopContainer(session.getContainerId())
                        .then(removeContainer(session.getContainerId()))
                        .then(Mono.fromRunnable(() -> session.setStatus("STOPPED")))
                        .then(terminalSessionRepository.save(session)))
                .then();
    }

    private record CreatedContainer(String id, String name) {
    }

    public Mono<String> execCommand(String containerId, String command) {
        return execDirectCommand(containerId, "sh", "-c", command);
    }

    private Mono<String> execDirectCommand(String containerId, String... command) {
        return Mono.fromCallable(() -> {
            ExecCreateCmdResponse execCreate = dockerClient.execCreateCmd(containerId)
                    .withAttachStdout(true)
                    .withAttachStderr(true)
                    .withCmd(command)
                    .exec();

            AtomicReference<StringBuilder> output = new AtomicReference<>(new StringBuilder());
            CountDownLatch latch = new CountDownLatch(1);

            dockerClient.execStartCmd(execCreate.getId())
                    .exec(new ResultCallback.Adapter<Frame>() {
                        @Override
                        public void onNext(Frame frame) {
                            if (frame != null && frame.getPayload() != null) {
                                output.get().append(new String(
                                        frame.getPayload(),
                                        StandardCharsets.UTF_8));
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

    public Mono<TerminalSession> alignExpiry(TerminalSession session, LocalDateTime expiresAt) {
        return Mono.fromCallable(() -> {
                    try {
                        return Boolean.TRUE.equals(
                                dockerClient.inspectContainerCmd(session.getContainerId())
                                        .exec()
                                        .getState()
                                        .getRunning()
                        );
                    } catch (NotFoundException ignored) {
                        return false;
                    }
                })
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(running -> {
                    if (!running) {
                        session.setStatus("STOPPED");
                        return terminalSessionRepository.save(session).then(Mono.empty());
                    }
                    if (java.util.Objects.equals(session.getExpiresAt(), expiresAt)) {
                        return Mono.just(session);
                    }
                    session.setExpiresAt(expiresAt);
                    return terminalSessionRepository.save(session);
                });
    }

    @Scheduled(fixedRate = 60000) // Every minute
    public void cleanupExpiredContainers() {
        LocalDateTime now = LocalDateTime.now();
        terminalSessionRepository.findByStatus("RUNNING")
                .flatMap(session -> resolveContainerExpiry(session, now))
                .filter(session -> session.getExpiresAt() != null && !session.getExpiresAt().isAfter(now))
                .flatMap(session -> {
                    log.info(
                            "Challenge time ended; cleaning up container for session {}",
                            session.getProjectSessionId());
                    return stopContainer(session.getContainerId())
                            .then(removeContainer(session.getContainerId()))
                            .then(Mono.fromRunnable(() -> {
                                session.setStatus("STOPPED");
                            }))
                            .then(terminalSessionRepository.save(session));
                })
                .subscribe(
                        s -> log.info("Cleaned up expired terminal session {}", s.getId()),
                        e -> log.error("Expired-container cleanup error: {}", e.getMessage())
                );
    }

    private Mono<TerminalSession> resolveContainerExpiry(TerminalSession terminalSession, LocalDateTime now) {
        if (terminalSession.getExpiresAt() != null) {
            return Mono.just(terminalSession);
        }

        return projectSessionRepository.findById(
                        terminalSession.getProjectSessionId())
                .flatMap(projectSession -> {
                    if (projectSession.getExpiresAt() != null) {
                        terminalSession.setExpiresAt(projectSession.getExpiresAt());
                        return terminalSessionRepository.save(terminalSession);
                    }
                    if (projectSession.getProjectId() == null) {
                        terminalSession.setExpiresAt(now);
                        return terminalSessionRepository.save(terminalSession);
                    }

                    return Mono.zip(
                                    projectAccessRepository
                                            .findAllByProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                                                    projectSession.getProjectId(),
                                                    projectSession.getCandidateEmail(),
                                                    1)
                                            .next(),
                                    projectRepository.findById(projectSession.getProjectId())
                            )
                            .flatMap(tuple -> {
                                var access = tuple.getT1();
                                var project = tuple.getT2();
                                if (access.getActive() != 1
                                        || access.getStartedAt() == null
                                        || project.getEstimatedMinutes() <= 0) {
                                    terminalSession.setExpiresAt(now);
                                    return terminalSessionRepository.save(terminalSession);
                                }

                                LocalDateTime expiresAt =
                                        access.getStartedAt().plusMinutes(project.getEstimatedMinutes());
                                projectSession.setAccessStartedAt(access.getStartedAt());
                                projectSession.setExpiresAt(expiresAt);
                                projectSession.setUpdatedAt(now);
                                terminalSession.setExpiresAt(expiresAt);
                                return projectSessionRepository.save(projectSession)
                                        .then(terminalSessionRepository.save(terminalSession));
                            })
                            .switchIfEmpty(Mono.defer(() -> {
                                terminalSession.setExpiresAt(now);
                                return terminalSessionRepository.save(terminalSession);
                            }));
                })
                .switchIfEmpty(Mono.defer(() -> {
                    terminalSession.setExpiresAt(now);
                    return terminalSessionRepository.save(terminalSession);
                }))
                .onErrorResume(error -> {
                    log.warn("Could not resolve expiry for terminal session {}: {}",
                            terminalSession.getId(), error.getMessage());
                    return Mono.empty();
                });
    }

    public Mono<Void> updateFileInContainer(String sessionId, String path, String content) {
        return terminalSessionRepository.findFirstByProjectSessionIdAndStatusOrderByCreatedAtDesc(sessionId, "RUNNING")
                .flatMap(session -> {
                    ProjectFile file = ProjectFile.builder().path(path).content(content).isDirectory(false).build();
                    return Mono.fromRunnable(() -> copyFileToContainer(session.getContainerId(), file));
                });
    }

    public Mono<String> getFileContent(String sessionId, String path) {
        return terminalSessionRepository.findFirstByProjectSessionIdAndStatusOrderByCreatedAtDesc(sessionId, "RUNNING")
                .flatMap(session -> execDirectCommand(
                        session.getContainerId(),
                        "cat",
                        "/workspace/" + path))
                .switchIfEmpty(Mono.error(ApiException.conflict(
                        "The candidate workspace runtime is not available.")));
    }

    public Mono<PageResponse<String>> getFileTree(
            String sessionId,
            PageSpec pageSpec) {
        long offset = (long) pageSpec.page() * pageSpec.size();
        long firstLine = offset + 1;
        long lastLine = offset + pageSpec.size();
        String findFiles = "find . -type f"
                + " ! -path './.git/*'"
                + " ! -path './node_modules/*'"
                + " ! -path './.next/*'"
                + " ! -path './dist/*'"
                + " ! -path './build/*'"
                + " ! -name '.mutex-runtime.Dockerfile'"
                + " ! -name '.env'"
                + " ! -name '.env.*'"
                + " ! -name '*.env'";
        String command = "cd /workspace"
                + " && rm -f .mutex-runtime.Dockerfile"
                + " && total=$(" + findFiles
                + " | wc -l | tr -d ' ')"
                + " && printf '__MUTEX_TOTAL__%s\\n' \"$total\""
                + " && " + findFiles
                + " | sed 's|^./||'"
                + " | sort"
                + " | sed -n '" + firstLine + "," + lastLine + "p'";
        return terminalSessionRepository.findFirstByProjectSessionIdAndStatusOrderByCreatedAtDesc(sessionId, "RUNNING")
                .flatMap(session -> execCommand(
                        session.getContainerId(),
                        command))
                .switchIfEmpty(Mono.error(ApiException.conflict(
                        "The candidate workspace runtime is not available.")))
                .map(output -> {
                    if (output == null
                            || output.trim().isEmpty()
                            || output.startsWith("Error executing command")) {
                        return PageResponse.<String>of(
                                List.of(),
                                pageSpec.page(),
                                pageSpec.size(),
                                0);
                    }
                    List<String> lines = Arrays.stream(output.split("\n"))
                            .map(String::trim)
                            .filter(s -> !s.isEmpty())
                            .toList();
                    if (lines.isEmpty()
                            || !lines.get(0).startsWith(
                            "__MUTEX_TOTAL__")) {
                        throw ApiException.internalError(
                                "Could not read the project file tree");
                    }
                    long total = Long.parseLong(lines.get(0)
                            .substring("__MUTEX_TOTAL__".length()));
                    if (total > MAX_VISIBLE_WORKSPACE_FILES) {
                        throw ApiException.badRequest(
                                "Candidate workspaces may expose at most "
                                        + MAX_VISIBLE_WORKSPACE_FILES
                                        + " files");
                    }
                    List<String> items = lines.stream()
                            .skip(1)
                            .filter(path -> !isCandidateHiddenWorkspacePath(path))
                            .toList();
                    return PageResponse.of(
                            items,
                            pageSpec.page(),
                            pageSpec.size(),
                            total);
                });
    }

    public Mono<Void> syncFileUpdate(String sessionId, String path, String content) {
        return projectSessionRepository.findByProjectIdAndStatus(sessionId, "ACTIVE")
                .flatMap(session -> terminalSessionRepository.findFirstByProjectSessionIdAndStatusOrderByCreatedAtDesc(session.getId(), "RUNNING"))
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

    public Mono<Void> syncFileDelete(String sessionId, String path) {
        return projectSessionRepository.findByProjectIdAndStatus(sessionId, "ACTIVE")
                .flatMap(session -> terminalSessionRepository.findFirstByProjectSessionIdAndStatusOrderByCreatedAtDesc(session.getId(), "RUNNING"))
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

    public Mono<Void> extractR2ZipToContainer(String containerId, String projectArchiveKey) {
        return Mono.fromRunnable(() -> extractR2ZipToContainerSync(containerId, projectArchiveKey))
                .subscribeOn(Schedulers.boundedElastic())
                .then();
    }

    private void extractR2ZipToContainerSync(String containerId, String projectArchiveKey) {
        try {
            execQuiet(containerId, "mkdir", "-p", "/workspace");

            try (InputStream r2Stream = r2StorageService.getFileStream(projectArchiveKey)) {
                byte[] zipBytes = r2Stream.readAllBytes();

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
                log.info("Successfully synced R2 template to container {}", containerId);
            }
        } catch (Exception e) {
            log.error("Failed to sync R2 template to container {}: {}", containerId, e.getMessage(), e);
        }
    }

    public Mono<String> buildDockerImage(
            String imageTag,
            String projectArchiveKey,
            String dockerFilePath) {
        return Mono.fromCallable(() -> {
            Path tempDir = null;
            try {
                try {
                    dockerClient.pingCmd().exec();
                } catch (Exception error) {
                    throw new DockerRuntimeUnavailableException(
                            "Docker runtime is unavailable",
                            error);
                }
                tempDir = Files.createTempDirectory("mutex-build-" + UUID.randomUUID());
                Path buildRoot = tempDir.toAbsolutePath().normalize();

                try (InputStream r2Stream = r2StorageService.getFileStream(projectArchiveKey);
                     java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(r2Stream)) {
                    java.util.zip.ZipEntry zipEntry;
                    int entryCount = 0;
                    long expandedBytes = 0;
                    while ((zipEntry = zis.getNextEntry()) != null) {
                        entryCount++;
                        if (entryCount > MAX_BUILD_ARCHIVE_ENTRIES) {
                            throw new IllegalArgumentException(
                                    "Project ZIP contains too many files");
                        }
                        if (isForbiddenBuildContextPath(zipEntry.getName())) {
                            throw new IllegalArgumentException(
                                    "Project ZIP contains a forbidden secret file: "
                                            + zipEntry.getName());
                        }
                        Path destination = buildRoot.resolve(zipEntry.getName()).normalize();
                        if (!destination.startsWith(buildRoot)) {
                            throw new IllegalArgumentException(
                                    "Project ZIP contains an unsafe path: " + zipEntry.getName());
                        }
                        if (zipEntry.isDirectory()) {
                            Files.createDirectories(destination);
                        } else {
                            Files.createDirectories(destination.getParent());
                            try (OutputStream output = Files.newOutputStream(destination)) {
                                byte[] buffer = new byte[8192];
                                int read;
                                while ((read = zis.read(buffer)) != -1) {
                                    expandedBytes += read;
                                    if (expandedBytes > MAX_BUILD_ARCHIVE_BYTES) {
                                        throw new IllegalArgumentException(
                                                "Project ZIP expands beyond the supported size");
                                    }
                                    output.write(buffer, 0, read);
                                }
                            }
                        }
                        zis.closeEntry();
                    }
                }

                Path dockerFile = buildRoot.resolve(dockerFilePath).normalize();
                if (!dockerFile.startsWith(buildRoot) || !Files.isRegularFile(dockerFile)) {
                    throw new RuntimeException("Dockerfile not found at path: " + dockerFilePath);
                }
                Path runtimeDockerFile = buildRoot.resolve(".mutex-runtime.Dockerfile");
                Files.writeString(
                        runtimeDockerFile,
                        runtimeDockerfileFor(Files.readString(dockerFile, StandardCharsets.UTF_8)),
                        StandardCharsets.UTF_8);
                Path dockerIgnore = buildRoot.resolve(".dockerignore");
                Files.writeString(
                        dockerIgnore,
                        System.lineSeparator() + "!.mutex-runtime.Dockerfile" + System.lineSeparator(),
                        StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE,
                        java.nio.file.StandardOpenOption.APPEND);

                log.info("Building Docker image {} from {}", imageTag, dockerFilePath);

                String imageId = dockerClient.buildImageCmd(buildRoot.toFile())
                        .withDockerfile(runtimeDockerFile.toFile())
                        .withTags(new java.util.HashSet<>(java.util.Collections.singletonList(imageTag)))
                        .exec(new com.github.dockerjava.api.command.BuildImageResultCallback())
                        .awaitImageId();

                log.info("Successfully built Docker image {} ({})", imageTag, imageId);
                return imageId;
            } catch (DockerRuntimeUnavailableException error) {
                log.warn(
                        "Cannot build Docker image {} because the Docker runtime is unavailable: {}",
                        imageTag,
                        rootCauseMessage(error));
                throw error;
            } catch (Exception e) {
                log.warn(
                        "Failed to build Docker image {}: {}",
                        imageTag,
                        e.getMessage());
                throw new RuntimeException("Docker build failed", e);
            } finally {
                if (tempDir != null) {
                    try {
                        org.springframework.util.FileSystemUtils.deleteRecursively(tempDir);
                    } catch (Exception cleanupError) {
                        log.debug(
                                "Could not delete temporary Docker build directory {}: {}",
                                tempDir,
                                cleanupError.getMessage());
                    }
                }
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private static String rootCauseMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null || message.isBlank()
                ? current.getClass().getSimpleName()
                : message;
    }

    static final class DockerRuntimeUnavailableException extends RuntimeException {
        DockerRuntimeUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    static String runtimeDockerfileFor(String recruiterDockerfile) {
        String finalStageUser = null;
        boolean inFinalStage = false;
        for (String line : recruiterDockerfile.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.regionMatches(true, 0, "FROM ", 0, 5)) {
                inFinalStage = true;
                finalStageUser = null;
            } else if (inFinalStage
                    && trimmed.regionMatches(true, 0, "USER ", 0, 5)) {
                String user = trimmed.substring(5).trim();
                int commentIndex = user.indexOf(" #");
                finalStageUser = commentIndex >= 0
                        ? user.substring(0, commentIndex).trim()
                        : user;
            }
        }

        StringBuilder prepared = new StringBuilder(recruiterDockerfile.stripTrailing());
        prepared.append(System.lineSeparator())
                .append(System.lineSeparator())
                .append("# Mutex candidate runtime workspace")
                .append(System.lineSeparator())
                .append("USER 0")
                .append(System.lineSeparator())
                .append("COPY . /workspace")
                .append(System.lineSeparator())
                .append("RUN rm -f /workspace/.mutex-runtime.Dockerfile && chmod -R a+rwX /workspace")
                .append(System.lineSeparator())
                .append("WORKDIR /workspace")
                .append(System.lineSeparator());
        if (finalStageUser != null && !finalStageUser.isBlank()) {
            prepared.append("USER ")
                    .append(finalStageUser)
                    .append(System.lineSeparator());
        }
        return prepared.toString();
    }

    public static boolean isCandidateHiddenWorkspacePath(String entryName) {
        if (entryName == null || entryName.isBlank()) {
            return true;
        }
        String normalized = entryName.replace('\\', '/').toLowerCase(Locale.ROOT);
        String filename = normalized.substring(normalized.lastIndexOf('/') + 1);
        return filename.equals(".mutex-runtime.dockerfile")
                || filename.equals(".env")
                || filename.startsWith(".env.")
                || filename.endsWith(".env");
    }

    static boolean isForbiddenBuildContextPath(String entryName) {
        if (entryName == null) {
            return true;
        }
        String normalized = entryName.replace('\\', '/').toLowerCase(Locale.ROOT);
        String filename = normalized.substring(normalized.lastIndexOf('/') + 1);
        boolean dotenvSecret = filename.equals(".env")
                || (filename.startsWith(".env.") && !filename.equals(".env.example"))
                || filename.endsWith(".env");
        return dotenvSecret
                || filename.endsWith(".pem")
                || filename.endsWith(".key")
                || filename.equals("id_rsa")
                || filename.equals("id_ed25519");
    }

    public Mono<Void> removeDockerImage(String imageReference) {
        if (imageReference == null || imageReference.isBlank()) {
            return Mono.empty();
        }
        return Mono.fromRunnable(() -> {
                    try {
                        dockerClient.removeImageCmd(imageReference)
                                .withForce(true)
                                .exec();
                        log.info("Removed retired Docker image {}", imageReference);
                    } catch (NotFoundException ignored) {
                        log.info("Retired Docker image {} was already absent", imageReference);
                    }
                })
                .subscribeOn(Schedulers.boundedElastic())
                .then();
    }

    public Mono<Integer> getMappedHostPort(String containerId, int containerPort) {
        return Mono.fromCallable(() -> {
            var inspect = dockerClient.inspectContainerCmd(containerId).exec();
            var bindings = inspect.getNetworkSettings().getPorts().getBindings();
            var portBinding = bindings.get(new ExposedPort(containerPort, com.github.dockerjava.api.model.InternetProtocol.TCP));
            if (portBinding != null && portBinding.length > 0) {
                return Integer.parseInt(portBinding[0].getHostPortSpec());
            }
            throw new RuntimeException("Port " + containerPort + " is not mapped.");
        }).subscribeOn(Schedulers.boundedElastic());
    }
}
