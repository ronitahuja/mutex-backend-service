package com.mutex.terminal.handler;

import com.github.dockerjava.api.command.ExecCreateCmdResponse;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.model.Frame;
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
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
@Slf4j
public class TerminalWebSocketHandler implements WebSocketHandler {
    private final DockerTerminalService dockerTerminalService;
    private final ProjectSessionRepository projectSessionRepository;
    private final TerminalSessionRepository terminalSessionRepository;

    private final Map<String, Sinks.Many<String>> outputSinks = new ConcurrentHashMap<>();
    private final Map<String, PipedOutputStream> inputStreams = new ConcurrentHashMap<>();

    @Override
    public Mono<Void> handle(WebSocketSession session) {
        String wsSessionId = session.getId();
        String projectId = extractProjectId(session.getHandshakeInfo().getUri());

        log.info("WebSocket connection: session={} projectId={}", wsSessionId, projectId);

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
            .flatMap(project ->
                terminalSessionRepository.findFirstByProjectIdAndStatusOrderByCreatedAtDesc(projectId, "RUNNING")
                    .switchIfEmpty(
                        dockerTerminalService.createAndStartContainer(
                            projectId, "system", project.getDockerImage(), project.getS3Key()
                        )
                    )
            )
            .doOnNext(ts -> {
                TerminalSession terminalSession = (TerminalSession) ts;
                try {
                    ExecCreateCmdResponse execCreate = dockerTerminalService.dockerClient.execCreateCmd(terminalSession.getContainerId())
                        .withAttachStdout(true)
                        .withAttachStderr(true)
                        .withAttachStdin(true)
                        .withTty(true)
                        .withCmd("sh")
                        .exec();

                    dockerTerminalService.dockerClient.execStartCmd(execCreate.getId())
                        .withTty(true)
                        .withStdIn(pin)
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
                try { out.close(); } catch (IOException ignored) {}
            }
            try { pin.close(); } catch (IOException ignored) {}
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
