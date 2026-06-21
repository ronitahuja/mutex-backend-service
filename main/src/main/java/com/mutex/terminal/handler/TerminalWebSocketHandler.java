package com.mutex.terminal.handler;

import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.ExecCreateCmdResponse;
import com.github.dockerjava.api.model.Frame;
import com.mutex.auth.repository.PracticeUserRepository;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.terminal.model.TerminalSession;
import com.mutex.terminal.repository.TerminalSessionRepository;
import com.mutex.terminal.service.DockerTerminalService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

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

    private boolean isSafeCommand(String cmd) {
        if (cmd == null || cmd.trim().isEmpty()) return true;
        String firstWord = cmd.trim().split("\\s+")[0];
        return SAFE_COMMANDS.contains(firstWord);
    }

    public void broadcastToProject(String sessionId, String message) {
        List<String> sessions = projectSessions.getOrDefault(sessionId, List.of());
        for (String wsSessionId : sessions) {
            Sinks.Many<String> sink = outputSinks.get(wsSessionId);
            if (sink != null) {
                sink.tryEmitNext(message);
            }
        }
    }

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

    public Flux<Map<String, String>> subscribeToRecruiterNotifications(String projectId) {
        Sinks.Many<Map<String, String>> sink = recruiterNotificationSinks.computeIfAbsent(projectId, k -> Sinks.many().multicast().onBackpressureBuffer());
        return sink.asFlux();
    }

    @Override
    public Mono<Void> handle(WebSocketSession session) {
        String wsSessionId = session.getId();
        String sessionId = extractSessionId(session.getHandshakeInfo().getUri());

        log.info("WebSocket connection: session={} sessionId={}", wsSessionId, sessionId);

        projectSessions.computeIfAbsent(sessionId, k -> new java.util.concurrent.CopyOnWriteArrayList<>()).add(wsSessionId);

        Sinks.Many<String> outputSink = Sinks.many().multicast().onBackpressureBuffer();
        outputSinks.put(wsSessionId, outputSink);

        PipedInputStream pin = new PipedInputStream();
        PipedOutputStream pout = new PipedOutputStream();
        try {
            pout.connect(pin);
        } catch (IOException e) {
            log.error("Pipe connect error", e);
            return Mono.empty();
        }
        inputStreams.put(wsSessionId, pout);

        Mono<Void> setupMono = projectSessionRepository.findById(sessionId)
                .flatMap(projectSession -> {
                    // Always fetch the projectS3Key and dockerFilePath from the template to get the latest upload
                    String projectConfigId = projectSession.getProjectId();
                    Mono<org.springframework.data.util.Pair<String, String>> projectInfoMono = (projectConfigId != null && !projectConfigId.isEmpty())
                            ? projectRepository.findById(projectConfigId)
                            .map(t -> org.springframework.data.util.Pair.of(
                                    t.getProjectS3Key() != null ? t.getProjectS3Key() : (projectSession.getProjectS3Key() != null ? projectSession.getProjectS3Key() : ""),
                                    t.getDockerFilePath() != null ? t.getDockerFilePath() : (projectSession.getDockerFilePath() != null ? projectSession.getDockerFilePath() : "Dockerfile")
                            ))
                            .defaultIfEmpty(org.springframework.data.util.Pair.of(
                                    projectSession.getProjectS3Key() != null ? projectSession.getProjectS3Key() : "",
                                    projectSession.getDockerFilePath() != null ? projectSession.getDockerFilePath() : "Dockerfile"
                            ))
                            : Mono.just(org.springframework.data.util.Pair.of(
                            projectSession.getProjectS3Key() != null ? projectSession.getProjectS3Key() : "",
                            projectSession.getDockerFilePath() != null ? projectSession.getDockerFilePath() : "Dockerfile"
                    ));

                    return projectInfoMono.flatMap(projectInfo -> {
                        String resolvedS3Key = projectInfo.getFirst();
                        String dockerFilePath = projectInfo.getSecond();

                        String imageTag;
                        if (projectConfigId != null && !projectConfigId.isEmpty()) {
                            imageTag = "mutex-template-" + projectConfigId.toLowerCase();
                        } else if (resolvedS3Key != null && !resolvedS3Key.isEmpty()) {
                            imageTag = "mutex-session-" + sessionId.toLowerCase();
                        } else {
                            imageTag = "node:20-alpine";
                        }

                        log.info("Container setup: sessionId={}, projectS3Key={}, imageTag={}, dockerFilePath={}", sessionId, resolvedS3Key, imageTag, dockerFilePath);

                        Mono<String> emailMono = Mono.just("system");
                        if ("PRACTICE".equals(projectSession.getUserRole()) || "CANDIDATE".equals(projectSession.getUserRole())) {
                            emailMono = practiceUserRepository.findById(projectSession.getUserId())
                                    .map(u -> u.getEmail() != null ? u.getEmail() : "system")
                                    .defaultIfEmpty("system");
                        } else if ("RECRUITER".equals(projectSession.getUserRole())) {
                            emailMono = recruiterUserRepository.findById(projectSession.getUserId())
                                    .map(u -> u.getCompanyEmail() != null ? u.getCompanyEmail() : "system")
                                    .defaultIfEmpty("system");
                        }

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
                .doOnNext(tsObj -> {
                    TerminalSession terminalSession = tsObj;
                    try {
                        ExecCreateCmdResponse execCreate = dockerTerminalService.dockerClient.execCreateCmd(terminalSession.getContainerId())
                                .withAttachStdout(true)
                                .withAttachStderr(true)
                                .withAttachStdin(true)
                                .withTty(true)
                                .withCmd("sh")
                                .exec();

                        // Wrap pin to suppress "Pipe closed" log spam on disconnect
                        java.io.InputStream safePin = new java.io.InputStream() {
                            @Override
                            public int read() throws IOException {
                                try {
                                    return pin.read();
                                } catch (IOException e) {
                                    if ("Pipe closed".equals(e.getMessage())) return -1;
                                    throw e;
                                }
                            }

                            @Override
                            public int read(byte[] b, int off, int len) throws IOException {
                                try {
                                    return pin.read(b, off, len);
                                } catch (IOException e) {
                                    if ("Pipe closed".equals(e.getMessage())) return -1;
                                    throw e;
                                }
                            }

                            @Override
                            public int available() throws IOException {
                                try {
                                    return pin.available();
                                } catch (IOException e) {
                                    if ("Pipe closed".equals(e.getMessage())) return 0;
                                    throw e;
                                }
                            }

                            @Override
                            public void close() throws IOException {
                                pin.close();
                            }
                        };

                        dockerTerminalService.dockerClient.execStartCmd(execCreate.getId())
                                .withTty(true)
                                .withStdIn(safePin)
                                .exec(new ResultCallback.Adapter<Frame>() {
                                    @Override
                                    public void onNext(Frame frame) {
                                        if (frame != null && frame.getPayload() != null) {
                                            outputSink.tryEmitNext(new String(frame.getPayload(), StandardCharsets.UTF_8));
                                        }
                                    }
                                });
                        outputSink.tryEmitNext("\r\n\033[32mContainer ready.\033[0m\r\n");
                        log.info("Interactive shell attached for container: {}", terminalSession.getContainerId());
                    } catch (Exception e) {
                        log.error("Failed to attach interactive shell: {}", e.getMessage(), e);
                        outputSink.tryEmitNext("\r\n\033[31mTerminal Error: " + e.getMessage() + "\033[0m\r\n");
                    }
                })
                .doOnError(e -> {
                    log.error("Failed to setup container for project {}: {}", sessionId, e.getMessage());
                    outputSink.tryEmitNext("\r\n\033[31mError: " + e.getMessage() + "\033[0m\r\n");
                })
                .then();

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

        Flux<WebSocketMessage> outgoing = outputSink.asFlux()
                .map(session::textMessage);

        Mono<Void> cleanup = Mono.fromRunnable(() -> {
            outputSinks.remove(wsSessionId);
            PipedOutputStream out = inputStreams.remove(wsSessionId);
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                }
            }
            try {
                pin.close();
            } catch (IOException ignored) {
            }

            List<String> sessions = projectSessions.get(sessionId);
            if (sessions != null) {
                sessions.remove(wsSessionId);
                if (sessions.isEmpty()) {
                    projectSessions.remove(sessionId);
                }
            }

            log.info("WebSocket disconnected: session={}", wsSessionId);
        });

        return setupMono
                .thenMany(Flux.merge(session.send(outgoing), incomingMono))
                .then()
                .doFinally(s -> cleanup.subscribe());
    }

    private String extractSessionId(URI uri) {
        String path = uri.getPath();
        String[] parts = path.split("/");
        return parts[parts.length - 1];
    }
}
