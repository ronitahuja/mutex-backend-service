package com.mutex.terminal.handler;

import com.mutex.common.exception.ApiException;
import com.mutex.tenant.service.TenantAccessService;
import com.mutex.terminal.service.ScreenStreamAuthorizationService;
import com.mutex.tenant.service.TenantRequestResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.CloseStatus;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.net.URI;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebRTC Signaling relay for screen streaming.
 * <p>
 * URL: /ws/screen/{projectId}/{email}?role=sender|receiver
 * <p>
 * The candidate browser connects as role=sender.
 * The recruiter browser connects as role=receiver.
 * This handler relays JSON signaling messages (SDP offer/answer, ICE candidates)
 * between the two peers so they can establish a direct WebRTC connection.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ScreenStreamWebSocketHandler implements WebSocketHandler {
    static final CloseStatus TENANT_INACTIVE =
            new CloseStatus(
                    4008,
                    TenantAccessService.INACTIVE_MESSAGE);

    private final ScreenStreamAuthorizationService authorizationService;
    private final TenantRequestResolver tenantRequestResolver;

    // key = "projectId:email", value = [senderSink, receiverSink]
    private final ConcurrentHashMap<String, Sinks.Many<String>> senderSinks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Sinks.Many<String>> receiverSinks = new ConcurrentHashMap<>();

    @Override
    public Mono<Void> handle(WebSocketSession session) {
        URI uri = session.getHandshakeInfo().getUri();
        String path = uri.getPath(); // /ws/screen/{projectId}/{email}
        var query = UriComponentsBuilder.fromUri(uri).build().getQueryParams();

        // Parse projectId and email from path
        // Path format: /ws/screen/{projectId}/{email}
        String[] parts = path.split("/");
        if (parts.length < 5) {
            log.warn("Invalid screen stream WS path: {}", path);
            return session.close();
        }
        String projectId = parts[3];
        String email = parts[4];
        String channelKey = channelKey(projectId, email);

        String peerRole = query.getFirst("role");
        String token = query.getFirst("token");

        return tenantRequestResolver.resolveRequired(
                        session.getHandshakeInfo().getHeaders().getOrigin(),
                        session.getHandshakeInfo().getHeaders().getHost() == null
                                ? null
                                : session.getHandshakeInfo().getHeaders()
                                        .getHost()
                                        .toString())
                .flatMap(tenant -> authorizationService.authorize(
                        projectId,
                        email,
                        peerRole,
                        token,
                        tenant.getId()))
                .then(Mono.defer(() -> {
                    log.info(
                            "Authorized screen stream WS: project={}, role={}",
                            projectId,
                            peerRole);
                    if ("sender".equals(peerRole)) {
                        return handleSender(session, channelKey, projectId);
                    }
                    return handleReceiver(session, channelKey, projectId);
                }))
                .onErrorResume(error -> {
                    log.warn(
                            "Rejected screen stream WS: project={}, reason={}",
                            projectId,
                            error.getClass().getSimpleName());
                    return session.close(closeStatusFor(error));
                });
    }

    private Mono<Void> handleSender(
            WebSocketSession session,
            String channelKey,
            String projectId
    ) {
        // Create a sink so receiver messages can be pushed to the sender (for answer/ICE from receiver)
        Sinks.Many<String> senderSink = Sinks.many().multicast().onBackpressureBuffer();
        senderSinks.put(channelKey, senderSink);

        // Forward incoming messages from sender to receiver
        Mono<Void> inbound = session.receive()
                .map(WebSocketMessage::getPayloadAsText)
                .doOnNext(msg -> {
                    Sinks.Many<String> recvSink = receiverSinks.get(channelKey);
                    if (recvSink != null) {
                        recvSink.tryEmitNext(msg);
                    }
                })
                .then();

        // Forward messages from receiver (answer/ICE) back to sender
        Mono<Void> outbound = session.send(
                senderSink.asFlux().map(session::textMessage)
        );

        return Mono.zip(inbound, outbound)
                .doFinally(signal -> {
                    log.debug("Screen sender disconnected: project={}", projectId);
                    senderSinks.remove(channelKey, senderSink);
                })
                .then();
    }

    private Mono<Void> handleReceiver(
            WebSocketSession session,
            String channelKey,
            String projectId
    ) {
        // Create a sink so sender messages can be pushed to the receiver (for offer/ICE from sender)
        Sinks.Many<String> receiverSink = Sinks.many().multicast().onBackpressureBuffer();
        receiverSinks.put(channelKey, receiverSink);

        // Forward incoming messages from receiver to sender (answer + ICE candidates)
        Mono<Void> inbound = session.receive()
                .map(WebSocketMessage::getPayloadAsText)
                .doOnNext(msg -> {
                    Sinks.Many<String> sendSink = senderSinks.get(channelKey);
                    if (sendSink != null) {
                        sendSink.tryEmitNext(msg);
                    }
                })
                .then();

        // Forward messages from sender (offer/ICE) to receiver
        Mono<Void> outbound = session.send(
                receiverSink.asFlux().map(session::textMessage)
        );

        return Mono.zip(inbound, outbound)
                .doFinally(signal -> {
                    log.debug("Screen receiver disconnected: project={}", projectId);
                    receiverSinks.remove(channelKey, receiverSink);
                })
                .then();
    }

    public boolean hasActiveSender(String projectId, String candidateEmail) {
        if (projectId == null || candidateEmail == null) {
            return false;
        }
        return senderSinks.containsKey(channelKey(projectId, candidateEmail));
    }

    private String channelKey(String projectId, String candidateEmail) {
        return projectId + ":" + candidateEmail.trim().toLowerCase(Locale.ROOT);
    }

    static CloseStatus closeStatusFor(Throwable error) {
        if (error instanceof ApiException apiException
                && TenantAccessService.INACTIVE_CODE.equals(
                        apiException.getCode())) {
            return TENANT_INACTIVE;
        }
        return CloseStatus.POLICY_VIOLATION;
    }
}
