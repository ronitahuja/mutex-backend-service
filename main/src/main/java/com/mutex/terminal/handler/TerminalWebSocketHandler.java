package com.mutex.terminal.handler;

import com.mutex.project.repository.ProjectRepository;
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
import java.net.URI;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
@Slf4j
public class TerminalWebSocketHandler implements WebSocketHandler {
    private final DockerTerminalService dockerTerminalService;
    private final ProjectRepository projectRepository;
    private final TerminalSessionRepository terminalSessionRepository;

    // Map of wsSessionId -> output sink
    private final Map<String, Sinks.Many<String>> outputSinks = new ConcurrentHashMap<>();
    // Map of wsSessionId -> containerId
    private final Map<String, String> containerIds = new ConcurrentHashMap<>();

    @Override
    public Mono<Void> handle(WebSocketSession session) {
        String wsSessionId = session.getId();
        String projectId = extractProjectId(session.getHandshakeInfo().getUri());

        log.info("WebSocket connection: session={} projectId={}", wsSessionId, projectId);

        Sinks.Many<String> outputSink = Sinks.many().multicast().onBackpressureBuffer();
        outputSinks.put(wsSessionId, outputSink);

        // Setup container on connect
        Mono<Void> setupMono = projectRepository.findById(projectId)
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
                containerIds.put(wsSessionId, terminalSession.getContainerId());
                outputSink.tryEmitNext("\r\n\033[32mContainer ready. Type your commands below.\033[0m\r\n$ ");
                log.info("Container ready: {}", terminalSession.getContainerId());
            })
            .doOnError(e -> {
                log.error("Failed to setup container for project {}: {}", projectId, e.getMessage());
                outputSink.tryEmitNext("\r\n\033[31mError: " + e.getMessage() + "\033[0m\r\n");
            })
            .then();

        // Handle incoming commands
        Mono<Void> incomingMono = session.receive()
            .map(WebSocketMessage::getPayloadAsText)
            .flatMap(command -> {
                String containerId = containerIds.get(wsSessionId);
                if (containerId == null) {
                    outputSink.tryEmitNext("Container not ready yet...\r\n");
                    return Mono.empty();
                }
                log.debug("Executing in {}: {}", containerId, command);
                return dockerTerminalService.updateLastActivity(wsSessionId)
                    .then(dockerTerminalService.execCommand(containerId, command))
                    .doOnNext(output -> {
                        outputSink.tryEmitNext(output + "\r\n$ ");
                    });
            })
            .then();

        // Send output to WebSocket
        Flux<WebSocketMessage> outgoing = outputSink.asFlux()
            .map(session::textMessage);

        // Cleanup on disconnect
        Mono<Void> cleanup = Mono.fromRunnable(() -> {
            String containerId = containerIds.remove(wsSessionId);
            outputSinks.remove(wsSessionId);
            if (containerId != null) {
                terminalSessionRepository.findByContainerId(containerId)
                    .flatMap(termSession -> {
                        termSession.setStatus("STOPPED");
                        return terminalSessionRepository.save(termSession);
                    })
                    .then(dockerTerminalService.stopContainer(containerId))
                    .then(dockerTerminalService.removeContainer(containerId))
                    .subscribe(
                        v -> log.info("Cleaned up container {} on disconnect", containerId),
                        e -> log.error("Cleanup error: {}", e.getMessage())
                    );
            }
            log.info("WebSocket disconnected: session={}", wsSessionId);
        });

        return setupMono
            .then(session.send(outgoing).doFinally(s -> cleanup.subscribe()))
            .doFinally(s -> cleanup.subscribe());
    }

    private String extractProjectId(URI uri) {
        String path = uri.getPath();
        String[] parts = path.split("/");
        return parts[parts.length - 1];
    }
}
