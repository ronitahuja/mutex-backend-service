# Java-Level Module Deep Dive: `terminal`

This document provides the exact line-by-line, code-block style explanation of the **Terminal and Workspace** module. This module provides a fully isolated Linux shell workspace for candidates using Docker containers, handles real-time bidirectional TTY streams, intercepts bash command sequences, routes port-mapped preview proxy connections, and handles screen stream WebRTC signaling.

---

## 1. `DockerTerminalService.java`

Manages the lifecycle of Docker containers and executes command sequences inside them.

```java
@Service
@Slf4j
public class DockerTerminalService {
    public final DockerClient dockerClient;
    private final ConcurrentHashMap<String, String> activeContainers = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, java.time.Instant> lastActivity = new ConcurrentHashMap<>();

    public DockerTerminalService() {
        DefaultDockerClientConfig config = DefaultDockerClientConfig.createDefaultConfigBuilder().build();
        DockerCmdExecFactory dockerCmdExecFactory = new JerseyDockerCmdExecFactory();
        this.dockerClient = DockerClientBuilder.getInstance(config)
                .withDockerCmdExecFactory(dockerCmdExecFactory)
                .build();
    }
```
*   `@Service`: Marks this class as a Spring Service component.
*   `activeContainers`: Maps WebSocket session IDs to active Docker container IDs.
*   `lastActivity`: Tracks the last instant of user activity for each session, used for inactivity garbage collection.
*   `DockerTerminalService()`: Constructor initializes the connection to the host Docker daemon using standard configurations and the Jersey HTTP execution factory.

```java
    public Mono<String> createAndStartContainer(String image, String projectId) {
        return Mono.fromCallable(() -> {
            String containerName = "mutex_term_" + projectId + "_" + UUID.randomUUID().toString().substring(0, 8);
            
            // Create container with resource limits and expose common web ports to random host ports
            CreateContainerResponse container = dockerClient.createContainerCmd(image)
                    .withName(containerName)
                    .withTty(true)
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
                            ))
                    .exec();

            dockerClient.startContainerCmd(container.getId()).exec();
            return container.getId();
        }).subscribeOn(Schedulers.boundedElastic());
    }
```
*   `createAndStartContainer(...)`: Spins up a new Docker container from the challenge image.
*   `withExposedPorts(...)`: Exposes common web application ports (`3000`, `5173`, `8080`, `4200`) inside the container environment.
*   `withNetworkMode("bridge")`: **Critical Networking Modification.** Switches to "bridge" mode to allow local network proxying so candidate web servers can be reached.
*   `withPortBindings(...)`: Binds internal container ports to random available ephemeral ports on the host.
*   `withHostConfig(...)`: Places resource limits on the container memory and CPU quota.
*   `subscribeOn(Schedulers.boundedElastic())`: Offloads blocking Docker API client calls to the elastic thread pool.

```java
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
```
*   `getMappedHostPort(...)`: Queries Docker to resolve the random ephemeral host port assigned to a container's internal service port.
*   `inspectContainerCmd(...)`: Invokes Docker client container inspection.
*   `bindings.get(...)`: Finds the host port mapped to the requested TCP port.
*   `subscribeOn(Schedulers.boundedElastic())`: Runs this blocking retrieval reactively on a bounded elastic thread pool.

```java
    public Mono<Void> stopAndRemoveContainer(String containerId) {
        return Mono.fromRunnable(() -> {
            try {
                dockerClient.stopContainerCmd(containerId).withTimeout(5).exec();
                dockerClient.removeContainerCmd(containerId).exec();
                log.info("Stopped and removed container: {}", containerId);
            } catch (Exception e) {
                log.error("Error stopping container {}: {}", containerId, e.getMessage());
            }
        }).subscribeOn(Schedulers.boundedElastic()).then();
    }
```
*   `stopAndRemoveContainer(...)`: Stops a container (with a 5-second grace period) and deletes it to free up resources.

```java
    public void registerContainer(String sessionId, String containerId) {
        activeContainers.put(sessionId, containerId);
        lastActivity.put(sessionId, java.time.Instant.now());
    }

    public void unregisterContainer(String sessionId) {
        activeContainers.remove(sessionId);
        lastActivity.remove(sessionId);
    }

    public Mono<Void> updateLastActivity(String sessionId) {
        return Mono.fromRunnable(() -> lastActivity.put(sessionId, java.time.Instant.now()))
                .subscribeOn(Schedulers.parallel()).then();
    }
```
*   Manages memory maps for candidate WebSocket sessions.

```java
    @Scheduled(fixedRate = 60000)
    public void cleanupIdleContainers() {
        java.time.Instant now = java.time.Instant.now();
        lastActivity.forEach((sessionId, lastTime) -> {
            if (java.time.Duration.between(lastTime, now).toMinutes() >= 30) {
                String containerId = activeContainers.get(sessionId);
                if (containerId != null) {
                    log.info("Container {} has been idle for 30 minutes. Initiating shutdown.", containerId);
                    stopAndRemoveContainer(containerId)
                            .doOnSuccess(v -> unregisterContainer(sessionId))
                            .subscribe();
                }
            }
        });
    }
}
```
*   `cleanupIdleContainers()`: **Garbage Collector.** Scheduled cron runs every 60 seconds. Checks if a session has had no keystrokes for 30 minutes, automatically stopping and deleting the container to prevent resource leaks.

---

## 2. `TerminalWebSocketHandler.java`

Handles TTY inputs, buffers typed command keys, intercepts unsafe patterns, routes shell streams, and publishes command approval notifications to recruiters.

```java
@Component
@RequiredArgsConstructor
@Slf4j
public class TerminalWebSocketHandler implements WebSocketHandler {
    private final DockerTerminalService dockerTerminalService;
    private final ProjectSessionRepository projectSessionRepository;
    private final TerminalSessionRepository terminalSessionRepository;
    private final ProjectRepository projectRepository;
    private final PracticeUserRepository practiceUserRepository;
    private final RecruiterUserRepository recruiterUserRepository;

    private final Map<String, Sinks.Many<String>> outputSinks = new ConcurrentHashMap<>();
    private final Map<String, PipedOutputStream> inputStreams = new ConcurrentHashMap<>();
    private final Map<String, List<String>> projectSessions = new ConcurrentHashMap<>();
    
    // Command interception state
    private final Map<String, StringBuilder> lineBuffers = new ConcurrentHashMap<>();
    private final Map<String, Boolean> pendingApproval = new ConcurrentHashMap<>();
    
    // Recruiter approval sinks
    private final Map<String, Sinks.Many<Map<String, String>>> recruiterNotificationSinks = new ConcurrentHashMap<>();

    private static final List<String> SAFE_COMMANDS = List.of(
            "npm", "node", "ls", "cat", "cd", "pwd", "echo", "clear", 
            "mkdir", "touch", "rm", "mv", "cp", "git", "yarn", "pnpm", "npx"
    );
```
*   `TerminalWebSocketHandler`: WebFlux WebSocket handler.
*   `lineBuffers`: Stores keystroke buffers mapped by websocket session ID to reconstruct entire commands.
*   `pendingApproval`: Tracks blocked sessions waiting for recruiter input. Key is project session ID.
*   `recruiterNotificationSinks`: Maps project IDs to multicast SSE Sinks to stream command authorization notifications.
*   `SAFE_COMMANDS`: Whitelisted commands. Non-whitelisted commands (e.g., custom scripts, database runs) require recruiter approval.

```java
    public void approveCommand(String sessionId) {
        pendingApproval.put(sessionId, false);
        List<String> sessions = projectSessions.getOrDefault(sessionId, List.of());
        for (String wsSessionId : sessions) {
            PipedOutputStream out = inputStreams.get(wsSessionId);
            if (out != null) {
                try {
                    out.write("\r".getBytes(StandardCharsets.UTF_8));
                    out.flush();
                } catch (IOException ignored) {}
            }
            Sinks.Many<String> sink = outputSinks.get(wsSessionId);
            if (sink != null) sink.tryEmitNext("\r\n\u001b[32mCommand Approved.\u001b[0m\r\n");
        }
    }

    public void rejectCommand(String sessionId) {
        pendingApproval.put(sessionId, false);
        List<String> sessions = projectSessions.getOrDefault(sessionId, List.of());
        for (String wsSessionId : sessions) {
            PipedOutputStream out = inputStreams.get(wsSessionId);
            if (out != null) {
                try {
                    out.write(3); // Ctrl+C
                    out.flush();
                } catch (IOException ignored) {}
            }
            Sinks.Many<String> sink = outputSinks.get(wsSessionId);
            if (sink != null) sink.tryEmitNext("\r\n\u001b[31mCommand Rejected by Recruiter.\u001b[0m\r\n");
        }
    }
```
*   `approveCommand(sessionId)`: Marks the command as approved and writes a return carriage `\r` to the target session stdin to execute the command, outputting a green confirmation message to the candidate's terminal screen.
*   `rejectCommand(sessionId)`: Rejects the command and writes control character `3` (`Ctrl+C`) to terminate the current input buffer, printing a red rejection warning message.

```java
        Mono<Void> incomingMono = session.receive()
                .map(WebSocketMessage::getPayloadAsText)
                .flatMap(command -> {
                    PipedOutputStream out = inputStreams.get(wsSessionId);
                    if (out != null) {
                        try {
                            StringBuilder buffer = lineBuffers.computeIfAbsent(wsSessionId, k -> new StringBuilder());
                            
                            // If currently pending approval, block all typing
                            if (pendingApproval.getOrDefault(sessionId, false)) {
                                return Mono.empty();
                            }

                            for (char c : command.toCharArray()) {
                                if (c == '\r') {
                                    String fullCmd = buffer.toString().trim();
                                    if (!isSafeCommand(fullCmd)) {
                                        pendingApproval.put(sessionId, true);
                                        outputSink.tryEmitNext("\r\n\u001b[33mCommand '" + fullCmd + "' pending recruiter approval...\u001b[0m\r\n");
                                        
                                        // Notify recruiter
                                        Sinks.Many<Map<String, String>> recruiterSink = recruiterNotificationSinks.get(sessionId);
                                        if (recruiterSink != null) {
                                            recruiterSink.tryEmitNext(Map.of(
                                                "type", "COMMAND_APPROVAL",
                                                "command", fullCmd,
                                                "sessionId", sessionId
                                            ));
                                        }
                                        buffer.setLength(0);
                                        continue; // Do NOT write \r to out
                                    } else {
                                        buffer.setLength(0);
                                    }
                                } else if (c == 127 || c == '\b') { // Backspace
                                    if (buffer.length() > 0) buffer.setLength(buffer.length() - 1);
                                } else if (c == 3) { // Ctrl+C
                                    buffer.setLength(0);
                                } else {
                                    buffer.append(c);
                                }
                                out.write(c);
                            }
                            out.flush();
                            dockerTerminalService.updateLastActivity(wsSessionId).subscribe();
                        } catch (IOException e) {
                            log.error("Write error", e);
                        }
                    }
                    return Mono.empty();
                })
                .then();
```
*   `incomingMono`: Listens to keystroke events from the candidate.
*   `pendingApproval.getOrDefault(...)`: Blocks typing input if a command is already held for recruiter moderation.
*   `c == '\r'`: When a carriage return is received, the buffered command is matched against `isSafeCommand()`. If unsafe:
    1. It blocks the terminal by setting `pendingApproval` to `true`.
    2. Emits a yellow security warning to the candidate's output stream.
    3. Emits a `COMMAND_APPROVAL` event containing the command and session ID to the recruiter's SSE sink.
    4. Skips writing the `\r` character to the container stdin, preventing execution.

---

## 3. `TerminalController.java`

REST mappings supporting administrative recruiter interception actions and notifications.

```java
@RestController
@RequestMapping("/api/terminal")
@RequiredArgsConstructor
@PreAuthorize("hasRole('RECRUITER')")
public class TerminalController {

    private final TerminalWebSocketHandler terminalWebSocketHandler;

    @PostMapping("/{sessionId}/approve-command")
    public Mono<ResponseEntity<Void>> approveCommand(
            @PathVariable String sessionId,
            @RequestParam boolean approved) {
        
        return Mono.fromRunnable(() -> {
            if (approved) {
                terminalWebSocketHandler.approveCommand(sessionId);
            } else {
                terminalWebSocketHandler.rejectCommand(sessionId);
            }
        }).thenReturn(ResponseEntity.ok().build());
    }

    @GetMapping(value = "/notifications/{projectId}", produces = org.springframework.http.MediaType.TEXT_EVENT_STREAM_VALUE)
    public reactor.core.publisher.Flux<org.springframework.http.codec.ServerSentEvent<java.util.Map<String, String>>> getNotifications(@PathVariable String projectId) {
        return terminalWebSocketHandler.subscribeToRecruiterNotifications(projectId)
                .map(data -> org.springframework.http.codec.ServerSentEvent.<java.util.Map<String, String>>builder()
                        .data(data)
                        .build());
    }
}
```
*   `TerminalController`: Secured REST controller (recruiter access only).
*   `approveCommand(...)`: Processes a recruiter decision. True triggers terminal input release and execution, false fires Ctrl+C termination.
*   `getNotifications(...)`: Streams live SSE notifications for a specific `projectId` to the recruiter dashboard.

---

## 4. `PreviewProxyController.java`

Handles request proxying, enabling preview of full-stack services running inside candidate workspaces.

```java
@RestController
@RequestMapping("/api/preview")
@RequiredArgsConstructor
@Slf4j
public class PreviewProxyController {

    private final DockerTerminalService dockerTerminalService;
    private final TerminalSessionRepository terminalSessionRepository;
    private final WebClient webClient = WebClient.builder().build();

    @RequestMapping("/{sessionId}/{port}/**")
    public Mono<Void> proxyRequest(
            @PathVariable String sessionId,
            @PathVariable int port,
            ServerHttpRequest request,
            ServerHttpResponse response) {
        
        return org.springframework.security.core.context.ReactiveSecurityContextHolder.getContext()
                .map(ctx -> ctx.getAuthentication().getName())
                .flatMap(username -> terminalSessionRepository.findFirstBySessionIdAndStatusOrderByCreatedAtDesc(sessionId, "RUNNING")
                        .switchIfEmpty(Mono.error(new RuntimeException("Terminal session not found or not running")))
                        .flatMap(session -> dockerTerminalService.getMappedHostPort(session.getContainerId(), port))
                )
                .flatMap(hostPort -> {
                    String path = request.getURI().getPath().replaceFirst("/api/preview/" + sessionId + "/" + port, "");
                    if (path.isEmpty()) path = "/";
                    String query = request.getURI().getQuery() != null ? "?" + request.getURI().getQuery() : "";
                    
                    String targetUrl = "http://localhost:" + hostPort + path + query;
                    
                    return webClient.method(request.getMethod() != null ? request.getMethod() : HttpMethod.GET)
                            .uri(URI.create(targetUrl))
                            .headers(headers -> {
                                headers.putAll(request.getHeaders());
                                headers.remove("Host");
                            })
                            .body(request.getBody(), DataBuffer.class)
                            .exchangeToMono(clientResponse -> {
                                response.setStatusCode(clientResponse.statusCode());
                                response.getHeaders().putAll(clientResponse.headers().asHttpHeaders());
                                response.getHeaders().remove("X-Frame-Options");
                                response.getHeaders().remove("Content-Security-Policy");
                                return response.writeWith(clientResponse.bodyToFlux(DataBuffer.class));
                            });
                })
                .onErrorResume(e -> {
                    log.error("Proxy error: {}", e.getMessage());
                    response.setStatusCode(org.springframework.http.HttpStatus.BAD_GATEWAY);
                    return response.setComplete();
                });
    }
}
```
*   `PreviewProxyController`: Proxies requests dynamically to the running container port.
*   `ReactiveSecurityContextHolder`: Validates recruiter/candidate context.
*   `dockerTerminalService.getMappedHostPort(...)`: Resolves the mapped host port for the requested container port.
*   `headers.remove("Host")`: Clears incoming host headers so target web client resolves the local port properly.
*   `response.getHeaders().remove(...)`: Strips `X-Frame-Options` and `Content-Security-Policy` headers to permit rendering of the candidate app in frontend iframes.

---

## 5. `ScreenStreamWebSocketHandler.java`

Handles WebRTC signaling exchanges between the recruiter's and candidate's browser peers.

```java
@Component
@Slf4j
public class ScreenStreamWebSocketHandler implements WebSocketHandler {
    private final ConcurrentHashMap<String, Sinks.Many<String>> senderSinks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Sinks.Many<String>> receiverSinks = new ConcurrentHashMap<>();

    @Override
    public Mono<Void> handle(WebSocketSession session) {
        String path = session.getHandshakeInfo().getUri().getPath();
        String[] parts = path.split("/");
        if (parts.length < 5) return session.close(CloseStatus.BAD_DATA);

        String projectId = parts[3];
        String email = parts[4];
        String query = session.getHandshakeInfo().getUri().getQuery();
        String role = parseQueryParam(query, "role");

        String channelKey = projectId + "_" + email;

        if ("sender".equals(role)) {
            return handleSender(session, channelKey);
        } else if ("receiver".equals(role)) {
            return handleReceiver(session, channelKey);
        }
        return session.close(CloseStatus.BAD_DATA);
    }
```
*   `ScreenStreamWebSocketHandler`: Routes WebRTC signaling payloads.
*   `channelKey`: Scopes messages to specific candidate-project pairs (`projectId` + `email`).
*   `role`: Identifies browser peers (candidate as `sender`, recruiter as `receiver`).

```java
    private Mono<Void> handleSender(WebSocketSession session, String channelKey) {
        Sinks.Many<String> senderSink = Sinks.many().multicast().onBackpressureBuffer();
        senderSinks.put(channelKey, senderSink);

        Mono<Void> inbound = session.receive()
                .map(WebSocketMessage::getPayloadAsText)
                .doOnNext(msg -> {
                    Sinks.Many<String> recvSink = receiverSinks.get(channelKey);
                    if (recvSink != null) recvSink.tryEmitNext(msg);
                })
                .then();

        Mono<Void> outbound = session.send(senderSink.asFlux().map(session::textMessage));

        return Mono.zip(inbound, outbound).then()
                .doFinally(sig -> {
                    senderSinks.remove(channelKey);
                    log.info("Sender disconnected from stream channel: {}", channelKey);
                });
    }
```
*   `handleSender(...)`: Maps candidate signaling handlers. Pipes incoming messages to the receiver's sink, and routes outgoing streams back through the sender socket.

```java
    private Mono<Void> handleReceiver(WebSocketSession session, String channelKey) {
        Sinks.Many<String> receiverSink = Sinks.many().multicast().onBackpressureBuffer();
        receiverSinks.put(channelKey, receiverSink);

        Mono<Void> inbound = session.receive()
                .map(WebSocketMessage::getPayloadAsText)
                .doOnNext(msg -> {
                    Sinks.Many<String> sendSink = senderSinks.get(channelKey);
                    if (sendSink != null) sendSink.tryEmitNext(msg);
                })
                .then();

        Mono<Void> outbound = session.send(receiverSink.asFlux().map(session::textMessage));

        return Mono.zip(inbound, outbound).then()
                .doFinally(sig -> {
                    receiverSinks.remove(channelKey);
                    log.info("Receiver disconnected from stream channel: {}", channelKey);
                });
    }

    private String parseQueryParam(String query, String name) {
        if (query == null) return null;
        for (String param : query.split("&")) {
            String[] pair = param.split("=");
            if (pair.length > 1 && pair[0].equals(name)) return pair[1];
        }
        return null;
    }
}
```
*   `handleReceiver(...)`: Maps recruiter signaling handlers, maintaining symmetric signaling queues.

---

## 6. Models and Repositories

*   **`TerminalSession.java`**: MongoDB entity. Fields: `id`, `sessionId`, `userId`, `containerId`, `containerName`, `status` (`RUNNING`/`STOPPED`), `createdAt`, `lastActivityAt`.
*   **`TerminalSessionRepository.java`**: Fields: `findBySessionIdAndUserId(String sessionId, String userId)`, `findBySessionId(String sessionId)`.
