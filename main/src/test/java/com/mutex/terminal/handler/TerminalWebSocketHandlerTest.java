package com.mutex.terminal.handler;

import com.mutex.project.model.Project;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.terminal.model.TerminalSession;
import com.mutex.terminal.repository.TerminalSessionRepository;
import com.mutex.terminal.service.DockerTerminalService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.reactive.socket.HandshakeInfo;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.net.URI;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.mockito.Mockito.argThat;

@ExtendWith(MockitoExtension.class)
class TerminalWebSocketHandlerTest {

    @Mock
    private DockerTerminalService dockerTerminalService;

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private TerminalSessionRepository terminalSessionRepository;

    @Mock
    private com.mutex.project.repository.ProjectSessionRepository projectSessionRepository;

    @Mock
    private WebSocketSession webSocketSession;

    @InjectMocks
    private TerminalWebSocketHandler handler;

    @BeforeEach
    void setUp() {
        HandshakeInfo handshakeInfo = mock(HandshakeInfo.class);
        when(webSocketSession.getId()).thenReturn("test-session-123");
        when(webSocketSession.getHandshakeInfo()).thenReturn(handshakeInfo);
        when(handshakeInfo.getUri()).thenReturn(URI.create("ws://localhost:8080/ws/terminal/proj123"));
        when(webSocketSession.receive()).thenReturn(Flux.empty());
        when(webSocketSession.send(any())).thenReturn(Mono.empty());
    }
}
