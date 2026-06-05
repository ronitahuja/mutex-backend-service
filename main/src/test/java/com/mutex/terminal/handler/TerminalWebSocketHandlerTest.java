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
import reactor.test.StepVerifier;

import java.net.URI;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TerminalWebSocketHandlerTest {

    @Mock
    private DockerTerminalService dockerTerminalService;

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private TerminalSessionRepository terminalSessionRepository;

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

    @Test
    void disconnectShouldUpdateSessionStatusToStopped() {
        // Arrange
        String projectId = "proj123";
        String containerId = "container123";
        Project project = new Project();
        project.setId(projectId);
        project.setDockerImage("node:20-alpine");

        TerminalSession mockSession = new TerminalSession();
        mockSession.setId("ts-1");
        mockSession.setProjectId(projectId);
        mockSession.setContainerId(containerId);
        mockSession.setStatus("RUNNING");

        when(projectRepository.findById(projectId)).thenReturn(Mono.just(project));
        when(terminalSessionRepository.findFirstByProjectIdAndStatusOrderByCreatedAtDesc(projectId, "RUNNING")).thenReturn(Mono.empty());
        
        when(dockerTerminalService.createAndStartContainer(eq(projectId), anyString(), anyString(), any()))
            .thenReturn(Mono.just(mockSession));
            
        when(dockerTerminalService.stopContainer(containerId)).thenReturn(Mono.empty());
        when(dockerTerminalService.removeContainer(containerId)).thenReturn(Mono.empty());
        
        // Mock the cleanup queries that SHOULD be called
        when(terminalSessionRepository.findByContainerId(containerId))
            .thenReturn(Mono.just(mockSession));
        when(terminalSessionRepository.save(any(TerminalSession.class)))
            .thenReturn(Mono.just(mockSession));

        // Act
        reactor.core.publisher.Sinks.Many<org.springframework.web.reactive.socket.WebSocketMessage> receiveSink = reactor.core.publisher.Sinks.many().unicast().onBackpressureBuffer();
        when(webSocketSession.receive()).thenReturn(receiveSink.asFlux());
        
        Mono<Void> handlerMono = handler.handle(webSocketSession);
        handlerMono.subscribe();
        
        // Push a message to simulate disconnect/complete
        receiveSink.tryEmitComplete();
        
        // Assert
        // We verify that the repository was called to fetch the running session and save it as STOPPED
        verify(terminalSessionRepository, times(1)).findFirstByProjectIdAndStatusOrderByCreatedAtDesc(projectId, "RUNNING"); // once in setup
        verify(terminalSessionRepository, times(1)).findByContainerId(containerId); // once in cleanup
        verify(terminalSessionRepository, times(1)).save(argThat(ts -> "STOPPED".equals(ts.getStatus())));
        
        verify(dockerTerminalService, times(1)).stopContainer(containerId);
        verify(dockerTerminalService, times(1)).removeContainer(containerId);
    }
}
