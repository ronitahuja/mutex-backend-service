# Java-Level Module Deep Dive: `terminal`

This is the exact, line-by-line, Java-level explanation of the **Terminal** module. This is arguably the most complex module in the backend, as it bridges the gap between Spring Boot, WebSockets, and the Docker Daemon to provide a live coding environment.

---

## 1. `TerminalWebSocketHandler.java` (The Bridge)

This class implements Spring's `WebSocketHandler`. Its entire job is to handle the TCP stream when a user connects to `/ws/terminal/{sessionId}`.

```java
@Component
@RequiredArgsConstructor
@Slf4j
public class TerminalWebSocketHandler implements WebSocketHandler {
    private final DockerTerminalService dockerTerminalService;
```
*   `@Component`: Instructs Spring to manage this class as a Singleton.
*   `implements WebSocketHandler`: Forces us to override the `handle(WebSocketSession)` method, which is the entry point for WebSocket streams.

```java
    @Override
    public Mono<Void> handle(WebSocketSession session) {
        String path = session.getHandshakeInfo().getUri().getPath();
        String sessionId = path.substring(path.lastIndexOf('/') + 1);
```
*   When a user connects, we extract the URI (e.g., `/ws/terminal/65abcdef123`) and parse out the `sessionId`.

```java
        return dockerTerminalService.startSession(sessionId)
                .flatMap(containerId -> {
```
*   We immediately call the `DockerTerminalService`. This tells the backend: "Someone connected. Go spin up an isolated Docker container for this session ID, and give me back the `containerId`".
*   `flatMap`: We wait for the container to finish booting up before proceeding.

```java
                    Mono<Void> input = session.receive()
                            .map(WebSocketMessage::getPayloadAsText)
                            .flatMap(msg -> dockerTerminalService.writeToTerminal(containerId, msg))
                            .then();
```
*   **The Input Stream**: `session.receive()` returns a continuous, infinite stream (`Flux`) of incoming messages from the frontend browser (e.g., the user typing 'l', 's', 'Enter').
*   `getPayloadAsText()`: Extracts the raw string.
*   `flatMap(...)`: For every keystroke received, we fire it off to `writeToTerminal`, which executes that keystroke inside the running Docker container.

```java
                    Mono<Void> output = dockerTerminalService.getTerminalOutput(containerId)
                            .flatMap(msg -> session.send(Mono.just(session.textMessage(msg))));
```
*   **The Output Stream**: We listen to `getTerminalOutput()`, which returns an infinite stream of strings coming *from* the Docker container (e.g., the result of the `ls` command).
*   `session.send(...)`: For every chunk of text Docker spits out, we send it back over the WebSocket to the React frontend.

```java
                    return Mono.zip(input, output).then();
                })
                .doFinally(sig -> dockerTerminalService.stopSession(sessionId).subscribe());
    }
}
```
*   `Mono.zip(input, output)`: We bind the Input stream and Output stream together so they run concurrently.
*   `doFinally()`: If the user closes their browser tab or the connection drops, this triggers automatically. It tells the `DockerTerminalService` to destroy the container to free up server RAM.

---

## 2. `DockerTerminalService.java` (The Engine)

This is the heavy lifter. It uses the `docker-java` library to programmatically execute bash commands, start containers, and pipe streams.

```java
    private final DockerClient dockerClient;
    private final Map<String, Sinks.Many<String>> outputSinks = new ConcurrentHashMap<>();
    private final Map<String, OutputStream> inputStreams = new ConcurrentHashMap<>();
```
*   `dockerClient`: The client we configured in `DockerConfig.java` to talk to the Docker daemon.
*   `outputSinks`: A `ConcurrentHashMap` mapping a `containerId` to a `Sinks.Many<String>`. A "Sink" is a Reactor concept—it's essentially a programmatic pipe. We push Docker's raw output into this pipe, and `TerminalWebSocketHandler` listens at the other end.
*   `inputStreams`: Maps a `containerId` to an active Java `OutputStream`. We write frontend keystrokes to this stream to simulate typing.

### Creating the Container (`startSession`)

```java
    public Mono<String> startSession(String sessionId) {
        return projectSessionRepository.findByProjectIdAndStatus(sessionId, "ACTIVE")
                .flatMap(session -> {
                    String image = session.getDockerImage();
                    // ... fallback image logic ...
                    return Mono.fromCallable(() -> {
                        CreateContainerResponse container = dockerClient.createContainerCmd(image)
                                .withCmd("/bin/sh")
                                .withTty(true)
                                .withStdinOpen(true)
                                .withHostConfig(new HostConfig().withAutoRemove(true))
                                .exec();
```
*   `fromCallable`: Wraps the blocking Docker API call in a reactive Mono.
*   `withCmd("/bin/sh")`: Tells Docker to start a shell session immediately.
*   `withTty(true) & withStdinOpen(true)`: **Crucial**. This allocates a pseudo-TTY and keeps the standard input open. Without this, the container would immediately exit because it thinks no one is typing.
*   `withAutoRemove(true)`: Tells Docker to automatically delete the container the second it stops (saves disk space).

```java
                        dockerClient.startContainerCmd(container.getId()).exec();
```
*   Actually boots up the container.

### Attaching to the Container (The Magic)

```java
                        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer();
                        outputSinks.put(container.getId(), sink);
                        
                        ExecCreateCmdResponse exec = dockerClient.execCreateCmd(container.getId())
                                .withAttachStdout(true)
                                .withAttachStderr(true)
                                .withAttachStdin(true)
                                .withTty(true)
                                .withCmd("/bin/sh")
                                .exec();
```
*   We create an `exec` instance inside the running container. This is equivalent to running `docker exec -it <id> /bin/sh`. We attach Stdout (output), Stderr (errors), and Stdin (input).

```java
                        dockerClient.execStartCmd(exec.getId())
                                .withDetach(false)
                                .withTty(true)
                                .exec(new ResultCallback.Adapter<Frame>() {
                                    @Override
                                    public void onNext(Frame frame) {
                                        if (frame != null && frame.getPayload() != null) {
                                            sink.tryEmitNext(new String(frame.getPayload(), StandardCharsets.UTF_8));
                                        }
                                    }
                                });
```
*   `execStartCmd`: We attach a `ResultCallback`. Every time the Docker container prints something to the screen (a `Frame`), the `onNext()` method fires. We take the raw byte payload, convert it to a UTF-8 String, and push it into our `sink` (which flows back to the WebSocket).

### Writing Keystrokes (`writeToTerminal`)

```java
    public Mono<Void> writeToTerminal(String containerId, String input) {
        return Mono.fromRunnable(() -> {
            try {
                OutputStream os = inputStreams.get(containerId);
                if (os != null) {
                    os.write(input.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                }
            } catch (IOException e) { ... }
        }).subscribeOn(Schedulers.boundedElastic()).then();
    }
```
*   When the frontend sends a keystroke via WebSocket, we retrieve the `OutputStream` mapped to that specific container. We convert the string to bytes and `flush()` it directly into Docker's standard input. Docker processes the keystroke instantly!

### File Syncing (`extractS3ZipToContainerSync`)

```java
    private void extractS3ZipToContainerSync(String containerId, String projectS3Key) {
        try {
            execQuiet(containerId, "mkdir", "-p", "/workspace");
            try (InputStream s3Stream = localStorageService.getFileStream(projectS3Key)) {
                byte[] zipBytes = s3Stream.readAllBytes();
```
*   If a project has starter code (a ZIP file in the `storage` directory), we need to inject it into the container before the user starts.
*   We execute `mkdir /workspace` inside the container quietly.

```java
                ByteArrayOutputStream tarBaos = new ByteArrayOutputStream();
                try (TarArchiveOutputStream tarOut = new TarArchiveOutputStream(tarBaos)) {
                    TarArchiveEntry tarEntry = new TarArchiveEntry("project.zip");
                    tarEntry.setSize(zipBytes.length);
                    tarOut.putArchiveEntry(tarEntry);
                    tarOut.write(zipBytes);
                }
```
*   **Why a Tar?** The `docker-java` library's `copyArchiveToContainerCmd` ONLY accepts `.tar` files. So we take our standard `.zip` file, wrap it dynamically inside a `.tar` archive in-memory using `TarArchiveOutputStream`.

```java
                dockerClient.copyArchiveToContainerCmd(containerId)
                        .withRemotePath("/workspace")
                        .withTarInputStream(new ByteArrayInputStream(tarBaos.toByteArray()))
                        .exec();

                execQuiet(containerId, "sh", "-c", "cd /workspace && unzip -oq project.zip && rm project.zip");
            }
        }
    }
```
*   We inject the `.tar` into `/workspace` (Docker automatically unpacks the tar, leaving `project.zip` inside the folder).
*   Finally, we execute a command inside the container to `unzip` the file and delete the zip, leaving the user with a clean, initialized codebase!
