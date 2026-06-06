package com.mutex.ai.controller;

import com.mutex.ai.dto.ChatRequest;
import com.mutex.ai.dto.IndexRequest;
import com.mutex.ai.model.ChatSession;
import com.mutex.ai.service.AiChatService;
import com.mutex.ai.service.CodeIndexingService;
import com.mutex.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
@Slf4j
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "AI Chat", description = "AI-powered code assistance")
public class AiChatController {
    private final AiChatService aiChatService;
    private final CodeIndexingService codeIndexingService;

    @PostMapping(value = "/{projectId}/message", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Send a message and receive SSE-streamed response")
    public Flux<String> sendMessage(
            @PathVariable String projectId,
            @Valid @RequestBody ChatRequest request,
            Authentication authentication) {
        return aiChatService.sendMessage(projectId, authentication.getName(), request);
    }

    @GetMapping("/{projectId}/history")
    @Operation(summary = "Get chat history for a project")
    public Mono<ApiResponse<ChatSession>> getChatHistory(
            @PathVariable String projectId,
            Authentication authentication) {
        return aiChatService.getHistory(projectId, authentication.getName())
                .map(ApiResponse::success);
    }

    @DeleteMapping("/{projectId}/history")
    @Operation(summary = "Clear chat history for a project")
    public Mono<ApiResponse<Void>> clearHistory(
            @PathVariable String projectId,
            Authentication authentication) {
        return aiChatService.clearHistory(projectId, authentication.getName())
                .thenReturn(ApiResponse.successMessage("Chat history cleared"));
    }

    @PostMapping("/{projectId}/index")
    @Operation(summary = "Trigger re-indexing of project files for AI context")
    public Mono<ApiResponse<Void>> indexProject(
            @PathVariable String projectId,
            @RequestBody(required = false) IndexRequest request,
            Authentication authentication) {
        return codeIndexingService.indexProject(projectId)
                .thenReturn(ApiResponse.successMessage("Project indexing started"));
    }
}
