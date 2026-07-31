package com.mutex.ai.controller;

import com.mutex.ai.dto.ChatRequest;
import com.mutex.ai.dto.ChatStreamChunk;
import com.mutex.ai.service.AiChatService;
import com.mutex.auth.security.CandidateRequestScope;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.service.ProjectSessionService;
import org.junit.jupiter.api.Test;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AiChatControllerTest {

    @Test
    void framesEveryAssistantChunkAsAnSseMessage() {
        AiChatService service = mock(AiChatService.class);
        ProjectSessionService projectSessionService =
                mock(ProjectSessionService.class);
        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(
                        "candidate@example.com",
                        null,
                        List.of(new SimpleGrantedAuthority(
                                "ROLE_CANDIDATE")));
        authentication.setDetails(new CandidateRequestScope(
                "candidate@example.com",
                "tenant-1",
                "project-1",
                "access-1"));
        ChatRequest request = new ChatRequest(
                "hi",
                null,
                null,
                "option-1",
                "chat-1");
        when(projectSessionService.getAuthorizedCandidateSession(
                "session-1",
                "candidate@example.com",
                "project-1",
                "access-1",
                "tenant-1"))
                .thenReturn(Mono.just(ProjectSession.builder()
                        .id("session-1")
                        .build()));
        when(service.sendMessage(
                "session-1",
                "candidate@example.com",
                request,
                "tenant-1"))
                .thenReturn(Flux.just("Hello", " there"));

        Flux<ServerSentEvent<ChatStreamChunk>> response =
                new AiChatController(service, projectSessionService)
                        .sendMessage("session-1", request, authentication);

        StepVerifier.create(response)
                .assertNext(event -> {
                    org.junit.jupiter.api.Assertions.assertEquals(
                            "message",
                            event.event());
                    org.junit.jupiter.api.Assertions.assertEquals(
                            "Hello",
                            event.data().content());
                })
                .assertNext(event -> org.junit.jupiter.api.Assertions.assertEquals(
                        " there",
                        event.data().content()))
                .verifyComplete();
    }
}
