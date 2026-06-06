package com.mutex.terminal.handler;

import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.ExecCreateCmdResponse;
import com.github.dockerjava.api.model.Frame;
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

    private final Map<String, Sinks.Many<String>> outputSinks = new ConcurrentHashMap<>();
    private final Map<String, PipedOutputStream> inputStreams = new ConcurrentHashMap<>();
    private final Map<String, List<String>> projectSessions = new ConcurrentHashMap<>();

    public void broadcastToProject(String projectId, String message) {
        List<String> sessions = projectSessions.getOrDefault(projectId, List.of());
        for (String sessionId : sessions) {
            Sinks.Many<String> sink = outputSinks.get(sessionId);
            if (sink != null) {
                sink.tryEmitNext(message);
            }
        }
    }

    @Override
    public Mono<Void> handle(WebSocketSession session) {
        String wsSessionId = session.getId();
        String projectId = extractProjectId(session.getHandshakeInfo().getUri());

        log.info("WebSocket connection: session={} projectId={}", wsSessionId, projectId);

        projectSessions.computeIfAbsent(projectId, k -> new java.util.concurrent.CopyOnWriteArrayList<>()).add(wsSessionId);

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

        Mono<Void> setupMono = projectSessionRepository.findById(projectId)
                .flatMap(projectSession -> {
                    // Always fetch the s3Key from the template to get the latest upload
                    String templateId = projectSession.getTemplateId();
                    Mono<String> s3KeyMono = (templateId != null && !templateId.isEmpty())
                            ? projectRepository.findById(templateId)
                            .map(t -> t.getS3Key() != null ? t.getS3Key() : projectSession.getS3Key())
                            .defaultIfEmpty(projectSession.getS3Key() != null ? projectSession.getS3Key() : "")
                            : Mono.just(projectSession.getS3Key() != null ? projectSession.getS3Key() : "");

                    return s3KeyMono.flatMap(resolvedS3Key -> {
                        String dockerImage = projectSession.getDockerImage() != null ? projectSession.getDockerImage() : "node:20-alpine";
                        log.info("Container setup: projectId={}, s3Key={}, image={}", projectId, resolvedS3Key, dockerImage);
                        return terminalSessionRepository.findFirstByProjectIdAndStatusOrderByCreatedAtDesc(projectId, "RUNNING")
                                .switchIfEmpty(
                                        dockerTerminalService.createAndStartContainer(
                                                projectId, "system", dockerImage, resolvedS3Key
                                        )
                                );
                    });
                })
                .doOnNext(ts -> {
                    TerminalSession terminalSession = ts;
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
                    log.error("Failed to setup container for project {}: {}", projectId, e.getMessage());
                    outputSink.tryEmitNext("\r\n\033[31mError: " + e.getMessage() + "\033[0m\r\n");
                })
                .then();

        Mono<Void> incomingMono = session.receive()
                .map(WebSocketMessage::getPayloadAsText)
                .flatMap(command -> {
                    PipedOutputStream out = inputStreams.get(wsSessionId);
                    if (out != null) {
                        try {
                            out.write(command.getBytes(StandardCharsets.UTF_8));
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

            List<String> sessions = projectSessions.get(projectId);
            if (sessions != null) {
                sessions.remove(wsSessionId);
                if (sessions.isEmpty()) {
                    projectSessions.remove(projectId);
                }
            }

            log.info("WebSocket disconnected: session={}", wsSessionId);
        });

        return setupMono
                .thenMany(Flux.merge(session.send(outgoing), incomingMono))
                .then()
                .doFinally(s -> cleanup.subscribe());
    }

    private String extractProjectId(URI uri) {
        String path = uri.getPath();
        String[] parts = path.split("/");
        return parts[parts.length - 1];
    }
}
