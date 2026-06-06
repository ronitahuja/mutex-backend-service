package com.mutex.terminal.handler;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.net.URI;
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
@Slf4j
public class ScreenStreamWebSocketHandler implements WebSocketHandler {

    // key = "projectId:email", value = [senderSink, receiverSink]
    private final ConcurrentHashMap<String, Sinks.Many<String>> senderSinks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Sinks.Many<String>> receiverSinks = new ConcurrentHashMap<>();

    @Override
    public Mono<Void> handle(WebSocketSession session) {
        URI uri = session.getHandshakeInfo().getUri();
        String path = uri.getPath(); // /ws/screen/{projectId}/{email}
        String query = uri.getQuery(); // role=sender or role=receiver

        // Parse projectId and email from path
        // Path format: /ws/screen/{projectId}/{email}
        String[] parts = path.split("/");
        if (parts.length < 5) {
            log.warn("Invalid screen stream WS path: {}", path);
            return session.close();
        }
        String projectId = parts[3];
        String email = parts[4];
        String channelKey = projectId + ":" + email;

        boolean isSender = query != null && query.contains("role=sender");
        boolean isReceiver = query != null && query.contains("role=receiver");

        log.info("Screen stream WS connected: channel={}, role={}", channelKey, isSender ? "sender" : "receiver");

        if (isSender) {
            return handleSender(session, channelKey);
        } else if (isReceiver) {
            return handleReceiver(session, channelKey);
        } else {
            log.warn("Unknown role for screen stream WS: {}", query);
            return session.close();
        }
    }

    private Mono<Void> handleSender(WebSocketSession session, String channelKey) {
        // Create a sink so receiver messages can be pushed to the sender (for answer/ICE from receiver)
        Sinks.Many<String> senderSink = Sinks.many().multicast().onBackpressureBuffer();
        senderSinks.put(channelKey, senderSink);

        // Forward incoming messages from sender to receiver
        Mono<Void> inbound = session.receive()
                .map(WebSocketMessage::getPayloadAsText)
                .doOnNext(msg -> {
                    log.debug("Sender -> Receiver [{}]: {}", channelKey, msg.length() > 100 ? msg.substring(0, 100) + "..." : msg);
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
                    log.info("Sender disconnected: {}", channelKey);
                    senderSinks.remove(channelKey);
                })
                .then();
    }

    private Mono<Void> handleReceiver(WebSocketSession session, String channelKey) {
        // Create a sink so sender messages can be pushed to the receiver (for offer/ICE from sender)
        Sinks.Many<String> receiverSink = Sinks.many().multicast().onBackpressureBuffer();
        receiverSinks.put(channelKey, receiverSink);

        // Forward incoming messages from receiver to sender (answer + ICE candidates)
        Mono<Void> inbound = session.receive()
                .map(WebSocketMessage::getPayloadAsText)
                .doOnNext(msg -> {
                    log.debug("Receiver -> Sender [{}]: {}", channelKey, msg.length() > 100 ? msg.substring(0, 100) + "..." : msg);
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
                    log.info("Receiver disconnected: {}", channelKey);
                    receiverSinks.remove(channelKey);
                })
                .then();
    }
}
