package com.mutex.terminal.controller;

import com.mutex.terminal.handler.TerminalWebSocketHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.access.prepost.PreAuthorize;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/terminal")
@RequiredArgsConstructor
@PreAuthorize("hasRole('RECRUITER')")
public class TerminalController {

    private final TerminalWebSocketHandler terminalWebSocketHandler;

    @PostMapping("/{sessionId}/approve-command")
    public Mono<ResponseEntity<Void>> approveCommand(
            @PathVariable String sessionId,
            @RequestParam boolean approved) {
        
        return Mono.fromRunnable(() -> {
            if (approved) {
                terminalWebSocketHandler.approveCommand(sessionId);
            } else {
                terminalWebSocketHandler.rejectCommand(sessionId);
            }
        }).thenReturn(ResponseEntity.ok().build());
    }

    @GetMapping(value = "/notifications/{projectId}", produces = org.springframework.http.MediaType.TEXT_EVENT_STREAM_VALUE)
    public reactor.core.publisher.Flux<org.springframework.http.codec.ServerSentEvent<java.util.Map<String, String>>> getNotifications(@PathVariable String projectId) {
        return terminalWebSocketHandler.subscribeToRecruiterNotifications(projectId)
                .map(data -> org.springframework.http.codec.ServerSentEvent.<java.util.Map<String, String>>builder()
                        .data(data)
                        .build());
    }
}
