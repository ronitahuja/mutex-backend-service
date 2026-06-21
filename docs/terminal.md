# Java-Level Module Deep Dive: `terminal`

This document provides the exact line-by-line, code-block style explanation of the **Terminal** module. This module provides the core real-time infrastructure of the platform. It handles WebSockets for interactive browser terminals, WebRTC signaling for screen-sharing, and deeply integrates with the Docker Daemon via `docker-java` to spawn sandboxed IDE environments on the fly.

---

## 1. `DockerTerminalService.java`

The lowest-level class in the platform. This talks directly to the Linux Docker Daemon (usually via a UNIX socket or TCP port).

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class DockerTerminalService {
    public final DockerClient dockerClient; // From com.github.dockerjava
    private final TerminalSessionRepository terminalSessionRepository;
    private final LocalStorageService localStorageService;
```

```java
    @Value("${docker.container.memory-mb:512}")
    private int memoryMb;

    @Value("${docker.container.cpu-quota:50000}")
    private long cpuQuota;

    @Value("${docker.container.idle-timeout-minutes:30}")
    private int idleTimeoutMinutes;
```
*   Pulls hard resource limits from `application.yml`. Crucial for preventing candidates from crashing the server with infinite loops (`while(true)`) or memory leaks.

```java
    public Mono<TerminalSession> createAndStartContainer(String sessionId, String userId,
                                                         String imageTag, String dockerFilePath, String projectS3Key) {
        return Mono.fromCallable(() -> {
                    String containerName = "mutex-" + sessionId.substring(0, Math.min(8, sessionId.length()))
                            + "-" + System.currentTimeMillis()
                            + "-" + java.util.UUID.randomUUID().toString().substring(0, 6);
                    String image = imageTag != null ? imageTag : "node:20-alpine";
```
*   `createAndStartContainer()`: Generates a highly unique Linux container name to avoid naming collisions.

```java
                    try {
                        dockerClient.inspectImageCmd(image).exec();
                    } catch (NotFoundException e) {
                        if (image.startsWith("mutex-") && projectS3Key != null && !projectS3Key.isEmpty() && dockerFilePath != null && !dockerFilePath.isEmpty()) {
                            log.info("Image {} not found locally. Building on the fly...", image);
                            try {
                                buildDockerImage(image, projectS3Key, dockerFilePath).block();
                            } catch (Exception buildEx) {
                                // ... falls back to node:20-alpine ...
                            }
                        } else {
                            // ... simple pull from docker hub ...
                        }
                    }
```
*   **Lazy Loading Mechanism**: It first checks if the Docker image exists locally. If it doesn't, and it's a custom template (`mutex-`), it triggers an on-the-fly `buildDockerImage()` right before starting the container. If it's a public image (like `node:20-alpine`), it pulls it from Docker Hub.

```java
                    CreateContainerResponse container = dockerClient.createContainerCmd(image)
                            .withName(containerName)
                            .withTty(true)
                            .withStdinOpen(true)
                            .withAttachStdin(true)
                            .withAttachStdout(true)
                            .withAttachStderr(true)
                            .withWorkingDir("/workspace")
                            .withHostConfig(HostConfig.newHostConfig()
                                    .withMemory((long) memoryMb * 1024 * 1024)
                                    .withCpuQuota(cpuQuota)
                                    .withNetworkMode("none") // CRITICAL SECURITY FEATURE
                                    .withAutoRemove(false))
                            .exec();

                    String containerId = container.getId();
                    dockerClient.startContainerCmd(containerId).exec();
```
*   `createContainerCmd()`: Builds the container configuration.
*   `.withTty(true)` and `.withStdinOpen(true)`: These are required to keep the container alive and capable of receiving interactive keyboard input from the browser.
*   `.withNetworkMode("none")`: **Extremely important**. Completely severs the container's internet access so malicious candidates cannot download hacking tools, connect to botnets, or leak test cases to external servers.

```java
                    if (projectS3Key != null && !projectS3Key.isEmpty() && !image.startsWith("mutex-template-")) {
                        execQuiet(containerId, "mkdir", "-p", "/workspace");
                        extractS3ZipToContainerSync(containerId, projectS3Key);
                    }
                    return containerId;
                })
```
*   If this is a raw environment, it manually unzips the candidate's code into the `/workspace` folder.

```java
    public Mono<String> execCommand(String containerId, String command) {
        return Mono.fromCallable(() -> {
                    String[] cmdParts = new String[]{"sh", "-c", command};
                    ExecCreateCmdResponse execCreate = dockerClient.execCreateCmd(containerId)
                            .withAttachStdout(true)
                            .withAttachStderr(true)
                            .withCmd(cmdParts)
                            .exec();
```
*   `execCommand()`: A utility to execute a single, non-interactive bash command (like `cat file.txt` or `mkdir folder`) inside an already running container.

```java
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
                                public void onComplete() { latch.countDown(); }
                            });

                    latch.await(30, TimeUnit.SECONDS);
                    return output.get().toString();
                })
```
*   Because Docker Java APIs are heavily asynchronous, it uses a `CountDownLatch` to block the Java thread for up to 30 seconds until the bash command finishes executing and returning its text output.

```java
    @Scheduled(fixedRate = 300000) // Every 5 minutes
    public void cleanupIdleContainers() {
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(idleTimeoutMinutes);
        terminalSessionRepository.findByStatus("RUNNING")
                .filter(session -> session.getLastActivityAt().isBefore(cutoff))
                .flatMap(session -> {
                    return stopContainer(session.getContainerId())
                            .then(removeContainer(session.getContainerId()))
                            // ... update DB ...
                })
    }
```
*   `cleanupIdleContainers()`: A Spring Cron Job. Every 5 minutes, it scans the database for containers that haven't received keyboard input in the last 30 minutes. It force-kills them to save AWS server costs.

```java
    public Mono<Void> buildDockerImage(String imageTag, String projectS3Key, String dockerFilePath) {
        return Mono.fromRunnable(() -> {
            java.nio.file.Path tempDir = null;
            try {
                tempDir = java.nio.file.Files.createTempDirectory("mutex-build-" + java.util.UUID.randomUUID().toString());
                // ... unzips S3 file into tempDir ...
                java.io.File dockerFile = new java.io.File(tempDir.toFile(), dockerFilePath);
                
                dockerClient.buildImageCmd(tempDir.toFile())
                        .withDockerfile(dockerFile)
                        .withTags(new java.util.HashSet<>(java.util.Collections.singletonList(imageTag)))
                        .exec(new com.github.dockerjava.api.command.BuildImageResultCallback())
                        .awaitImageId();
```
*   `buildDockerImage()`: Actually executes a `docker build -t imageTag .` command. It downloads the ZIP, extracts it to the server's local `/tmp` directory, points the Docker Daemon at the custom `Dockerfile`, waits for the build to finish, and then wipes the `/tmp` directory.

---

## 2. `TerminalWebSocketHandler.java`

Handles the persistent bi-directional connection between the frontend Xterm.js terminal and the backend Docker container.

```java
@Component
@RequiredArgsConstructor
@Slf4j
public class TerminalWebSocketHandler implements WebSocketHandler {
    private final DockerTerminalService dockerTerminalService;
    
    // In-memory maps to track active connections
    private final Map<String, Sinks.Many<String>> outputSinks = new ConcurrentHashMap<>();
    private final Map<String, PipedOutputStream> inputStreams = new ConcurrentHashMap<>();
    private final Map<String, List<String>> projectSessions = new ConcurrentHashMap<>();
```

```java
    @Override
    public Mono<Void> handle(WebSocketSession session) {
        String wsSessionId = session.getId();
        String sessionId = extractSessionId(session.getHandshakeInfo().getUri());
        // ... initializes Sinks and PipedStreams ...
```
*   `handle()`: Triggered when a browser opens a `ws://` connection.

```java
        Mono<Void> setupMono = projectSessionRepository.findById(sessionId)
                .flatMap(projectSession -> {
                    // ... complex logic to resolve the imageTag, dockerFilePath, and user email ...
                        return emailMono.flatMap(userEmail ->
                                terminalSessionRepository.findFirstBySessionIdAndStatusOrderByCreatedAtDesc(sessionId, "RUNNING")
                                        .switchIfEmpty(
                                                dockerTerminalService.createAndStartContainer(
                                                        sessionId, userEmail, imageTag, dockerFilePath, resolvedS3Key
                                                )
                                        )
                        );
                    });
                })
```
*   It asks the database: "Does this candidate already have a container running?". If yes, it attaches to it. If no, it spins one up instantly using `createAndStartContainer`.

```java
                .doOnNext(tsObj -> {
                    TerminalSession terminalSession = tsObj;
                    try {
                        ExecCreateCmdResponse execCreate = dockerTerminalService.dockerClient.execCreateCmd(terminalSession.getContainerId())
                                .withAttachStdout(true)
                                .withAttachStderr(true)
                                .withAttachStdin(true)
                                .withTty(true)
                                .withCmd("sh") // Launches a shell
                                .exec();
```
*   Once the container exists, it executes an interactive `sh` (shell) process inside the container.

```java
                        // Wrap pin to suppress "Pipe closed" log spam on disconnect
                        java.io.InputStream safePin = new java.io.InputStream() { ... };

                        dockerTerminalService.dockerClient.execStartCmd(execCreate.getId())
                                .withTty(true)
                                .withStdIn(safePin) // Browser -> Docker
                                .exec(new ResultCallback.Adapter<Frame>() {
                                    @Override
                                    public void onNext(Frame frame) { // Docker -> Browser
                                        if (frame != null && frame.getPayload() != null) {
                                            outputSink.tryEmitNext(new String(frame.getPayload(), StandardCharsets.UTF_8));
                                        }
                                    }
                                });
```
*   **The magical wiring**:
    *   It binds `safePin` (which receives keystrokes from the WebSocket) into Docker's `withStdIn`.
    *   It listens to `onNext(Frame)` (which captures text printed by Linux) and pushes it into the `outputSink` (which transmits to the WebSocket).

```java
        Mono<Void> incomingMono = session.receive()
                .map(WebSocketMessage::getPayloadAsText)
                .flatMap(command -> {
                    PipedOutputStream out = inputStreams.get(wsSessionId);
                    if (out != null) {
                        try {
                            out.write(command.getBytes(StandardCharsets.UTF_8));
                            out.flush();
                            dockerTerminalService.updateLastActivity(wsSessionId).subscribe();
                        } catch (IOException e) { ... }
                    }
                    return Mono.empty();
                })
                .then();
```
*   `incomingMono`: Listens to the browser. Every time the user presses a key in Xterm.js, it writes that byte into the `PipedOutputStream`, which feeds directly into the Docker shell. It also bumps the `updateLastActivity` timer to prevent the container from being garbage collected.

---

## 3. `ScreenStreamWebSocketHandler.java`

Acts as a WebRTC Signaling Server. It doesn't stream the actual video bytes (WebRTC is P2P), it just passes the setup coordinates between the Recruiter and Candidate browsers.

```java
@Component
@Slf4j
public class ScreenStreamWebSocketHandler implements WebSocketHandler {
    private final ConcurrentHashMap<String, Sinks.Many<String>> senderSinks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Sinks.Many<String>> receiverSinks = new ConcurrentHashMap<>();
```

```java
    @Override
    public Mono<Void> handle(WebSocketSession session) {
        // ... parses /ws/screen/{projectId}/{email}?role=sender ...
        
        if (isSender) {
            return handleSender(session, channelKey);
        } else if (isReceiver) {
            return handleReceiver(session, channelKey);
        }
    }
```
*   Identifies if the connection is from the Candidate (`role=sender`) or the Recruiter (`role=receiver`).

```java
    private Mono<Void> handleSender(WebSocketSession session, String channelKey) {
        Sinks.Many<String> senderSink = Sinks.many().multicast().onBackpressureBuffer();
        senderSinks.put(channelKey, senderSink);

        Mono<Void> inbound = session.receive()
                .map(WebSocketMessage::getPayloadAsText)
                .doOnNext(msg -> {
                    Sinks.Many<String> recvSink = receiverSinks.get(channelKey);
                    if (recvSink != null) {
                        recvSink.tryEmitNext(msg);
                    }
                })
                .then();
```
*   If the sender sends an SDP Offer or ICE Candidate, this handler catches the JSON payload and blindly drops it into the `receiverSink` so the Recruiter's browser can read it and establish the peer-to-peer video connection.

---

## 4. DTOs and Models

### Models
*   **`TerminalSession.java`**: The database entity representing a running container. Fields: `id`, `sessionId`, `userId`, `containerId` (the physical Linux Docker ID), `containerName`, `status` (`RUNNING`/`STOPPED`), `createdAt`, `lastActivityAt`.

### Repositories
*   **`TerminalSessionRepository.java`**: Used to look up the active container for a candidate so we don't accidentally spawn duplicates.
## 5. Web Preview Proxying (`PreviewProxyController.java`)

To support viewing full-stack apps running inside the container (e.g., `npm run dev`), we expose the container's ports to the host via Docker's Bridge networking mode.

```java
@RestController
@RequestMapping("/api/preview")
public class PreviewProxyController {
    // ... WebClient initialization ...
    
    @RequestMapping("/{sessionId}/{port}/**")
    public Mono<Void> proxyRequest(...) {
        // 1. Validates Session ID
        // 2. Looks up randomly mapped host port
        // 3. Forwards request using Spring WebClient
        // 4. Strips X-Frame-Options and Content-Security-Policy to allow iframe embedding
    }
}
```

*   **Security Risk Addressed:** By default, Spring Boot apps (and many frameworks) enforce `X-Frame-Options: DENY`. Stripping this on the proxy response allows the frontend to safely render the candidate's dev server within an `iframe` in the Editor without compromising the security of the main Mutex application.

## 6. Command Interception & Approval (`TerminalWebSocketHandler.java` & `TerminalController.java`)

```java
// Inside TerminalWebSocketHandler.java

    private boolean isSafeCommand(String cmd) {
        String baseCmd = cmd.split(" ")[0].toLowerCase();
        return baseCmd.equals("npm") || baseCmd.equals("node") || baseCmd.equals("ls") 
            || baseCmd.equals("cat") || baseCmd.equals("cd") || baseCmd.equals("pwd") 
            || baseCmd.equals("echo") || baseCmd.equals("clear");
    }
```
*   **Keystroke Buffering**: The WebSocket handler intercepts character-by-character TTY input from xterm.js. It buffers alphanumeric characters, handles backspaces (`\b`, `\u007F`), and waits for a Carriage Return (`\r`).
*   **Approval Flow**: If an unsafe command (e.g., `rm`, `apt-get`) is detected, it pauses the `\r` character from reaching the container.
*   **SSE Notifications**: It pushes a JSON payload via `recruiterNotificationSinks` (Server-Sent Events) to the Recruiter's dashboard.
*   **API Execution**: `TerminalController.java` exposes `POST /api/terminal/{sessionId}/approve-command` (secured with `@PreAuthorize("hasRole('RECRUITER')")`). If approved, the `\r` is pushed to the container stream. If rejected, an ASCII `3` (`Ctrl+C`) is pushed to clear the prompt.
