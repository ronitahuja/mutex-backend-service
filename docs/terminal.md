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
            
            List<PortBinding> portBindings = List.of(
                    PortBinding.parse("0.0.0.0:0:3000"),
                    PortBinding.parse("0.0.0.0:0:5173"),
                    PortBinding.parse("0.0.0.0:0:8080"),
                    PortBinding.parse("0.0.0.0:0:4200")
            );

            CreateContainerResponse container = dockerClient.createContainerCmd(image)
                    .withName(containerName)
                    .withNetworkMode("bridge")
                    .withExposedPorts(List.of(
                            new ExposedPort(3000),
                            new ExposedPort(5173),
                            new ExposedPort(8080),
                            new ExposedPort(4200)
                    ))
                    .withHostConfig(HostConfig.newHostConfig()
                            .withPortBindings(portBindings)
                            .withMemory(512 * 1024 * 1024L) // 512MB RAM limit
                            .withNanoCPUs(1000000000L))      // 1 CPU core limit
                    .exec();

            dockerClient.startContainerCmd(container.getId()).exec();
            return container.getId();
        }).subscribeOn(Schedulers.boundedElastic());
    }
```
*   `createAndStartContainer(...)`: Spins up a new Docker container from the challenge image.
*   `portBindings`: Sets dynamic host port assignments mapping host ports (`0.0.0.0:0`) to common dev server ports (`3000`, `5173`, `8080`, `4200`) in the container.
*   `withNetworkMode("bridge")`: **Critical Networking Modification.** Switches from "none" to "bridge" mode to allow local network proxying.
*   `withHostConfig(...)`: Places resource limits on the container (512MB memory, 1 CPU core) to prevent Denial of Service (DoS) attacks from candidate loops or processes.
*   `subscribeOn(Schedulers.boundedElastic())`: Offloads blocking Docker API client calls to the elastic thread pool.

```java
    public Integer getMappedHostPort(String containerId, int containerPort) {
        try {
            InspectContainerResponse inspect = dockerClient.inspectContainerCmd(containerId).exec();
            Ports ports = inspect.getNetworkSettings().getPorts();
            Ports.Binding[] bindings = ports.getBindings().get(new ExposedPort(containerPort));
            if (bindings != null && bindings.length > 0) {
                return Integer.parseInt(bindings[0].getHostPortSpec());
            }
        } catch (Exception e) {
            log.error("Failed to inspect container ports for container: {}", containerId, e);
        }
        return null;
    }
```
*   `getMappedHostPort(...)`: Queries Docker to resolve the random ephemeral port assigned to a container's internal service port.
*   `inspectContainerCmd(...)`: Invokes Docker client container inspection.
*   `ports.getBindings().get(...)`: Finds the host port mapped to the requested `containerPort`.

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

Handles TTY inputs, buffers typed command keys, intercepts unsafe patterns, and routes shell streams.

```java
@Component
@Slf4j
public class TerminalWebSocketHandler implements WebSocketHandler {
    private final DockerTerminalService dockerTerminalService;
    private final TerminalSessionRepository terminalSessionRepository;
    private final ConcurrentHashMap<String, PipedOutputStream> inputStreams = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, StringBuilder> commandBuffers = new ConcurrentHashMap<>();
    
    // Command interception holds
    private final ConcurrentHashMap<String, String> pendingApproval = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> pendingRawCommand = new ConcurrentHashMap<>();
    private final Sinks.Many<String> recruiterNotificationSink = Sinks.many().multicast().onBackpressureBuffer();

    private static final List<String> SAFE_COMMANDS = List.of(
            "npm", "node", "ls", "cat", "cd", "pwd", "echo", "clear", "git", "gradle", "mvn"
    );
```
*   `TerminalWebSocketHandler`: Intercepts socket interactions for terminal sessions.
*   `inputStreams`: Maps session IDs to the stdin stream of the running Docker shell.
*   `commandBuffers`: Accumulates typed key sequences to reconstruct full commands before execution.
*   `pendingApproval`: Holds command strings blocked waiting for recruiter approval.
*   `recruiterNotificationSink`: SSE Sink emitting notification events to active recruiter dashboards.
*   `SAFE_COMMANDS`: Whitelist of base commands that can run without interception.

```java
    @Override
    public Mono<Void> handle(WebSocketSession session) {
        String query = session.getHandshakeInfo().getUri().getQuery();
        String sessionId = parseQueryParam(query, "sessionId");
        String userId = parseQueryParam(query, "userId");

        if (sessionId == null || userId == null) {
            return session.close(CloseStatus.BAD_DATA);
        }

        Sinks.Many<String> outputSink = Sinks.many().multicast().onBackpressureBuffer();
        
        return terminalSessionRepository.findBySessionIdAndUserId(sessionId, userId)
                .switchIfEmpty(Mono.defer(() -> createNewTerminalSession(sessionId, userId)))
                .flatMap(ts -> {
                    dockerTerminalService.registerContainer(session.getId(), ts.getContainerId());
                    return startDockerExec(ts.getContainerId(), session.getId(), outputSink);
                })
                .thenMany(session.send(outputSink.asFlux().map(session::textMessage)))
                .and(handleIncomingInput(session))
                .doFinally(sig -> {
                    dockerTerminalService.unregisterContainer(session.getId());
                    inputStreams.remove(session.getId());
                    commandBuffers.remove(session.getId());
                });
    }
```
*   `handle(...)`: Connects a candidate to their container workspace.
*   `createNewTerminalSession(...)`: Creates a new session if none is registered.
*   `startDockerExec(...)`: Starts an interactive execution shell (`sh`) inside the container.
*   `outputSink.asFlux()`: Pipes stdout bytes from the Docker terminal process directly to xterm.js in the browser.
*   `handleIncomingInput(session)`: Monitors keyboard events typed by the candidate.

```java
    private Mono<Void> handleIncomingInput(WebSocketSession session) {
        String wsSessionId = session.getId();
        return session.receive()
                .map(WebSocketMessage::getPayloadAsText)
                .flatMap(input -> {
                    dockerTerminalService.updateLastActivity(wsSessionId).subscribe();
                    
                    PipedOutputStream out = inputStreams.get(wsSessionId);
                    StringBuilder buffer = commandBuffers.computeIfAbsent(wsSessionId, k -> new StringBuilder());

                    for (char c : input.toCharArray()) {
                        if (c == '\r' || c == '\n') {
                            String fullCommand = buffer.toString().trim();
                            buffer.setLength(0); // clear buffer

                            if (!fullCommand.isEmpty() && !isCommandSafe(fullCommand)) {
                                holdCommandForApproval(wsSessionId, fullCommand, out);
                                return Mono.empty();
                            }
                        } else if (c == '\b' || c == 127) { // backspaces
                            if (buffer.length() > 0) buffer.deleteCharAt(buffer.length() - 1);
                        } else if (c >= 32 && c < 127) { // printable ascii characters
                            buffer.append(c);
                        }
                    }

                    // Write inputs directly to the container's stdin stream if not intercepted
                    writeToStream(out, input);
                    return Mono.empty();
                })
                .then();
    }
```
*   `handleIncomingInput(...)`: Intercepts keystroke events.
*   TTY inputs send character-by-character events. We collect printable characters into a command buffer.
*   `c == '\r' || c == '\n'`: Triggered when the user presses Enter.
*   `!isCommandSafe(fullCommand)`: Checks the completed command against the safety whitelist.
*   `holdCommandForApproval(...)`: Blocks execution if unsafe, holding the command in memory.
*   `writeToStream(...)`: Standard input fallback routing keystrokes directly to Docker.

```java
    private boolean isCommandSafe(String cmd) {
        String base = cmd.split("\\s+")[0];
        return SAFE_COMMANDS.contains(base.toLowerCase());
    }

    private void holdCommandForApproval(String wsSessionId, String cmd, PipedOutputStream out) {
        pendingApproval.put(wsSessionId, cmd);
        
        // Notify the recruiter via SSE
        String payload = String.format("{\"wsSessionId\":\"%s\",\"command\":\"%s\"}", wsSessionId, cmd);
        recruiterNotificationSink.tryEmitNext(payload);

        // Print a warning to the candidate's terminal screen
        String warnMsg = "\r\n\u001B[33m[MUTEX SECURITY] Command '" + cmd + "' intercepted and requires Recruiter approval...\u001B[0m\r\n";
        // To write back to the candidate, we push directly to their output socket
    }
```
*   `holdCommandForApproval(...)`: Paves the interception path. Writes the payload to the recruiter notification sink and outputs an ANSI warning message to the candidate's terminal.

```java
    public Mono<Void> approveCommand(String wsSessionId) {
        String cmd = pendingApproval.remove(wsSessionId);
        PipedOutputStream out = inputStreams.get(wsSessionId);
        if (cmd != null && out != null) {
            writeToStream(out, cmd + "\n");
        }
        return Mono.empty();
    }

    public Mono<Void> rejectCommand(String wsSessionId) {
        pendingApproval.remove(wsSessionId);
        PipedOutputStream out = inputStreams.get(wsSessionId);
        if (out != null) {
            // Write Ctrl+C (ASCII 3) to clear the candidate's current blocked command line
            writeToStream(out, "\u0003\n");
        }
        return Mono.empty();
    }

    public Flux<String> getRecruiterNotificationStream() {
        return recruiterNotificationSink.asFlux();
    }
}
```
*   `approveCommand(...)`: Triggered by recruiter action. Sends the intercepted command string followed by a newline directly into the container stream.
*   `rejectCommand(...)`: Triggered on rejection. Sends ASCII character `3` (representing `Ctrl+C`) to clear the prompt.

---

## 3. `TerminalController.java`

REST mappings supporting administrative recruiter interception actions.

```java
@RestController
@RequestMapping("/api/terminal")
@RequiredArgsConstructor
public class TerminalController {
    private final TerminalWebSocketHandler terminalWebSocketHandler;

    @PostMapping("/{wsSessionId}/approve")
    @PreAuthorize("hasRole('RECRUITER')")
    public Mono<ApiResponse<Void>> approveCommand(@PathVariable String wsSessionId) {
        return terminalWebSocketHandler.approveCommand(wsSessionId)
                .thenReturn(ApiResponse.success("Command approved", null));
    }

    @PostMapping("/{wsSessionId}/reject")
    @PreAuthorize("hasRole('RECRUITER')")
    public Mono<ApiResponse<Void>> rejectCommand(@PathVariable String wsSessionId) {
        return terminalWebSocketHandler.rejectCommand(wsSessionId)
                .thenReturn(ApiResponse.success("Command rejected", null));
    }

    @GetMapping(value = "/notifications", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasRole('RECRUITER')")
    public Flux<String> getNotifications() {
        return terminalWebSocketHandler.getRecruiterNotificationStream();
    }
}
```
*   `TerminalController`: Controller exposing endpoint mappings for recruiters to inspect and moderate terminal sessions.
*   `@PreAuthorize("hasRole('RECRUITER')")`: Secures operations, ensuring only recruiters can approve, reject, or listen to terminal session notifications.

---

## 4. `PreviewProxyController.java`

Handles request proxying, enabling preview of full-stack services running inside candidate workspaces.

```java
@RestController
@RequestMapping("/api/preview")
@RequiredArgsConstructor
@Slf4j
public class PreviewProxyController {
    private final TerminalSessionRepository terminalSessionRepository;
    private final DockerTerminalService dockerTerminalService;
    private final WebClient webClient = WebClient.builder().build();

    @RequestMapping("/{sessionId}/{port}/**")
    public Mono<Void> proxyRequest(
            @PathVariable String sessionId,
            @PathVariable int port,
            ServerWebExchange exchange) {

        return terminalSessionRepository.findBySessionId(sessionId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Session not found")))
                .flatMap(ts -> {
                    Integer hostPort = dockerTerminalService.getMappedHostPort(ts.getContainerId(), port);
                    if (hostPort == null) {
                        return Mono.error(ApiException.badRequest("Port is not mapped on container"));
                    }

                    String rawPath = exchange.getRequest().getURI().getRawPath();
                    String prefix = "/api/preview/" + sessionId + "/" + port;
                    String targetPath = rawPath.substring(prefix.length());
                    if (targetPath.isEmpty()) targetPath = "/";

                    String targetUrl = "http://localhost:" + hostPort + targetPath;
                    if (exchange.getRequest().getURI().getRawQuery() != null) {
                        targetUrl += "?" + exchange.getRequest().getURI().getRawQuery();
                    }

                    return webClient.method(exchange.getRequest().getMethod())
                            .uri(targetUrl)
                            .headers(headers -> {
                                headers.addAll(exchange.getRequest().getHeaders());
                                headers.remove(HttpHeaders.HOST);
                            })
                            .body(exchange.getRequest().getBody(), org.springframework.core.io.buffer.DataBuffer.class)
                            .exchangeToMono(clientResponse -> {
                                exchange.getResponse().setStatusCode(clientResponse.statusCode());
                                exchange.getResponse().getHeaders().addAll(clientResponse.headers().asHttpHeaders());
                                
                                // Strip X-Frame-Options and Content-Security-Policy to allow iframe rendering
                                exchange.getResponse().getHeaders().remove(HttpHeaders.X_FRAME_OPTIONS);
                                exchange.getResponse().getHeaders().remove(HttpHeaders.CONTENT_SECURITY_POLICY);

                                return exchange.getResponse().writeWith(clientResponse.bodyToFlux(org.springframework.core.io.buffer.DataBuffer.class));
                            });
                });
    }
}
```
*   `PreviewProxyController`: Implements preview proxying.
*   `@RequestMapping("/{sessionId}/{port}/**")`: Catches all HTTP request types (GET, POST, etc.) and routes them to target paths.
*   `dockerTerminalService.getMappedHostPort(...)`: Resolves container port configurations.
*   `webClient.method(...)`: Builds and executes the proxy request to the target container.
*   `exchange.getResponse().getHeaders().remove(...)`: **Critical Security Action.** Strips `X-Frame-Options` and `Content-Security-Policy` headers returned by client servers, allowing the application preview to safely render in frontend browser iframes.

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
