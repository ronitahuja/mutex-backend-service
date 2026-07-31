package com.mutex.terminal.handler;

import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.ExecCreateCmdResponse;
import com.github.dockerjava.api.model.Frame;
import com.mutex.auth.service.JwtService;
import com.mutex.common.exception.ApiException;
import com.mutex.project.service.ProjectSessionService;
import com.mutex.tenant.service.TenantAccessService;
import com.mutex.tenant.service.TenantRequestResolver;
import com.mutex.terminal.dto.CommandApprovalRequest;
import com.mutex.terminal.model.TerminalSession;
import com.mutex.terminal.service.DockerTerminalService;
import com.mutex.terminal.service.ProjectImageService;
import com.mutex.terminal.service.TerminalCommandPolicy;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.CloseStatus;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
@Slf4j
public class TerminalWebSocketHandler implements WebSocketHandler {
    static final CloseStatus SESSION_EXPIRED =
            new CloseStatus(4001, "Interview time expired");
    static final CloseStatus SESSION_FORBIDDEN =
            new CloseStatus(4003, "Terminal access denied");
    static final CloseStatus SESSION_NOT_FOUND =
            new CloseStatus(4004, "Terminal session not found");
    static final CloseStatus TENANT_INACTIVE =
            new CloseStatus(
                    4008,
                    TenantAccessService.INACTIVE_MESSAGE);

    private final DockerTerminalService dockerTerminalService;
    private final ProjectImageService projectImageService;
    private final ProjectSessionService projectSessionService;
    private final TerminalCommandPolicy terminalCommandPolicy;
    private final JwtService jwtService;
    private final TenantAccessService tenantAccessService;
    private final TenantRequestResolver tenantRequestResolver;

    private final Map<String, Sinks.Many<String>> outputSinks = new ConcurrentHashMap<>();
    private final Map<String, PipedOutputStream> inputStreams = new ConcurrentHashMap<>();
    private final Map<String, List<String>> projectSessions = new ConcurrentHashMap<>();

    // Command interception state
    private final Map<String, StringBuilder> lineBuffers = new ConcurrentHashMap<>();
    private final Map<String, Boolean> pendingApproval = new ConcurrentHashMap<>();
    private final Map<String, CommandApprovalRequest> pendingCommands = new ConcurrentHashMap<>();
    private final Map<String, String> sessionProjectIds = new ConcurrentHashMap<>();
    private final Map<String, String> sessionCandidateEmails = new ConcurrentHashMap<>();

    public void broadcastToProject(String sessionId, String message) {
        List<String> sessions = projectSessions.getOrDefault(sessionId, List.of());
        for (String wsSessionId : sessions) {
            Sinks.Many<String> sink = outputSinks.get(wsSessionId);
            if (sink != null) {
                sink.tryEmitNext(message);
            }
        }
    }

    public List<CommandApprovalRequest> getPendingApprovals(String projectId) {
        return pendingCommands.values().stream()
                .filter(request -> projectId.equals(request.projectId()))
                .sorted(Comparator.comparing(CommandApprovalRequest::requestedAt))
                .toList();
    }

    public List<CommandApprovalRequest> getAllPendingApprovals() {
        return pendingCommands.values().stream()
                .sorted(Comparator.comparing(
                        CommandApprovalRequest::requestedAt))
                .toList();
    }

    public boolean respondToCommand(String sessionId, boolean approved) {
        CommandApprovalRequest request = pendingCommands.remove(sessionId);
        if (request == null) {
            return false;
        }
        pendingApproval.remove(sessionId);
        List<String> sessions = projectSessions.getOrDefault(sessionId, List.of());
        for (String wsSessionId : sessions) {
            PipedOutputStream out = inputStreams.get(wsSessionId);
            if (out != null) {
                try {
                    if (approved) {
                        out.write("\r".getBytes(StandardCharsets.UTF_8));
                    } else {
                        out.write(3); // Ctrl+C
                    }
                    out.flush();
                } catch (IOException ignored) {
                    // A disconnected candidate terminal cannot consume the decision.
                }
            }
            Sinks.Many<String> sink = outputSinks.get(wsSessionId);
            if (sink != null) {
                sink.tryEmitNext(approved
                        ? "\r\n\u001b[32mCommand approved by recruiter.\u001b[0m\r\n"
                        : "\r\n\u001b[31mCommand rejected by recruiter.\u001b[0m\r\n");
            }
        }
        return true;
    }

    @Override
    public Mono<Void> handle(WebSocketSession session) {
        String wsSessionId = session.getId();
        URI requestUri = session.getHandshakeInfo().getUri();
        String sessionId = extractSessionId(requestUri);
        CandidateSocketIdentity identity = authenticateCandidate(requestUri);
        if (identity == null) {
            log.warn("Rejected unauthenticated candidate terminal socket for session={}", sessionId);
            return session.close(CloseStatus.POLICY_VIOLATION);
        }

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

        Mono<Void> setupMono = tenantRequestResolver.resolveRequired(
                        session.getHandshakeInfo().getHeaders().getOrigin(),
                        session.getHandshakeInfo().getHeaders().getHost() == null
                                ? null
                                : session.getHandshakeInfo().getHeaders()
                                        .getHost()
                                        .toString())
                .filter(settings -> settings.getId().equals(
                        identity.tenantId()))
                .switchIfEmpty(Mono.error(ApiException.forbidden(
                        "Candidate terminal access denied")))
                .then(tenantAccessService
                .requireActiveSettings(identity.tenantId())
                .then(projectSessionService.getAuthorizedCandidateSession(
                        sessionId,
                        identity.email(),
                        identity.projectId(),
                        identity.projectAccessId(),
                        identity.tenantId()))
                .flatMap(projectSession -> {
                    String projectConfigId = projectSession.getProjectId();
                    if (projectConfigId == null || projectConfigId.isBlank()) {
                        return Mono.error(ApiException.conflict(
                                "This challenge does not have a prepared project runtime."));
                    }
                    if (!projectConfigId.equals(identity.projectId())) {
                        return Mono.error(ApiException.forbidden(
                                "Candidate terminal access denied"));
                    }

                    sessionProjectIds.put(sessionId, projectConfigId);
                    sessionCandidateEmails.put(
                            sessionId,
                            projectSession.getCandidateEmail());
                    return projectImageService.requireReadyImage(
                                    projectConfigId,
                                    identity.tenantId())
                            .flatMap(projectImage -> dockerTerminalService.getOrCreateCandidateContainer(
                                    sessionId,
                                    projectSession.getCandidateEmail(),
                                    projectImage,
                                    projectSession.getExpiresAt()));
                }))
                .filter(ignored -> session.isOpen())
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
                        throw new IllegalStateException(
                                "Interactive shell attachment failed",
                                e);
                    }
                })
                .then()
                .onErrorResume(error -> {
                    CloseStatus closeStatus = terminalCloseStatusFor(error);
                    if (closeStatus != null) {
                        log.info(
                                "Terminal setup rejected for candidate session {}: {}",
                                sessionId,
                                closeStatus.getReason());
                        return session.close(closeStatus);
                    }
                    log.error(
                            "Failed to setup container for candidate session {}: {}",
                            sessionId,
                            error.getMessage());
                    outputSink.tryEmitNext(
                            "\r\n\033[31mThe terminal could not be prepared. "
                                    + "The connection will retry.\033[0m\r\n");
                    return Mono.error(error);
                });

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
                                    if (!terminalCommandPolicy.isAlwaysAllowed(fullCmd)) {
                                        String projectId = sessionProjectIds.get(sessionId);
                                        String candidateEmail = sessionCandidateEmails.get(sessionId);
                                        if (projectId == null || candidateEmail == null) {
                                            return Mono.error(new IllegalStateException(
                                                    "Candidate terminal ownership was not resolved"));
                                        }
                                        CommandApprovalRequest approvalRequest =
                                                new CommandApprovalRequest(
                                                        projectId,
                                                        sessionId,
                                                        candidateEmail,
                                                        fullCmd,
                                                        LocalDateTime.now());
                                        pendingApproval.put(sessionId, true);
                                        pendingCommands.put(sessionId, approvalRequest);
                                        outputSink.tryEmitNext(
                                                "\r\n\u001b[33mThis command needs recruiter approval. "
                                                        + "The recruiter has been notified.\u001b[0m\r\n");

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
                        } catch (IOException e) {
                            log.error("Write error", e);
                        }
                    }
                    return Mono.empty();
                })
                .then();

        Flux<WebSocketMessage> outgoing = outputSink.asFlux()
                .map(session::textMessage);

        Runnable cleanup = () -> {
            outputSinks.remove(wsSessionId);
            lineBuffers.remove(wsSessionId);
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
                    pendingApproval.remove(sessionId);
                    pendingCommands.remove(sessionId);
                    sessionProjectIds.remove(sessionId);
                    sessionCandidateEmails.remove(sessionId);
                }
            }

            log.info("WebSocket disconnected: session={}", wsSessionId);
        };

        return setupMono
                .then(Mono.defer(() -> {
                    if (!session.isOpen()) {
                        return Mono.empty();
                    }
                    return Flux.merge(session.send(outgoing), incomingMono).then();
                }))
                .doFinally(signal -> cleanup.run());
    }

    static CloseStatus terminalCloseStatusFor(Throwable error) {
        if (!(error instanceof ApiException apiException)) {
            return null;
        }
        if (HttpStatus.GONE.equals(apiException.getStatus())) {
            return SESSION_EXPIRED;
        }
        if (TenantAccessService.INACTIVE_CODE.equals(
                apiException.getCode())) {
            return TENANT_INACTIVE;
        }
        if (HttpStatus.FORBIDDEN.equals(apiException.getStatus())
                || HttpStatus.UNAUTHORIZED.equals(apiException.getStatus())) {
            return SESSION_FORBIDDEN;
        }
        if (HttpStatus.NOT_FOUND.equals(apiException.getStatus())) {
            return SESSION_NOT_FOUND;
        }
        return null;
    }

    private String extractSessionId(URI uri) {
        String path = uri.getPath();
        String[] parts = path.split("/");
        return parts[parts.length - 1];
    }

    private CandidateSocketIdentity authenticateCandidate(URI uri) {
        try {
            String token = UriComponentsBuilder.fromUri(uri)
                    .build()
                    .getQueryParams()
                    .getFirst("token");
            if (token == null || token.isBlank()) {
                return null;
            }
            Claims claims = jwtService.parseToken(token);
            String role = claims.get("role", String.class);
            String email = claims.get("email", String.class);
            String subject = claims.getSubject();
            String tenantId = claims.get("tenantId", String.class);
            String projectId = claims.get("projectId", String.class);
            String projectAccessId = claims.get(
                    "projectAccessId",
                    String.class);
            if (!"CANDIDATE".equals(role)
                    || email == null || email.isBlank()
                    || subject == null
                    || !subject.equalsIgnoreCase(email)
                    || tenantId == null || tenantId.isBlank()
                    || projectId == null || projectId.isBlank()
                    || projectAccessId == null
                    || projectAccessId.isBlank()) {
                return null;
            }
            return new CandidateSocketIdentity(
                    email,
                    tenantId,
                    projectId,
                    projectAccessId);
        } catch (Exception error) {
            return null;
        }
    }

    private record CandidateSocketIdentity(
            String email,
            String tenantId,
            String projectId,
            String projectAccessId) {
    }
}
