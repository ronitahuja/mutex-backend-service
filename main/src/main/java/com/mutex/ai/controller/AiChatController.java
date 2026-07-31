package com.mutex.ai.controller;

import com.mutex.ai.dto.ChatRequest;
import com.mutex.ai.dto.ChatSessionSummary;
import com.mutex.ai.dto.ChatSessionPage;
import com.mutex.ai.dto.ChatStreamChunk;
import com.mutex.ai.dto.CreateChatSessionRequest;
import com.mutex.ai.model.ChatSession;
import com.mutex.ai.service.AiChatService;
import com.mutex.auth.security.CandidateRequestScope;
import com.mutex.common.dto.ApiResponse;
import com.mutex.common.dto.PageResponse;
import com.mutex.common.pagination.PageSpec;
import com.mutex.project.service.ProjectSessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
@Slf4j
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "AI Chat", description = "AI-powered code assistance")
@PreAuthorize("hasRole('CANDIDATE')")
public class AiChatController {
    private final AiChatService aiChatService;
    private final ProjectSessionService projectSessionService;

    @PostMapping(value = "/{projectId}/message", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Send a message and receive SSE-streamed response")
    public Flux<ServerSentEvent<ChatStreamChunk>> sendMessage(
            @PathVariable String projectId,
            @Valid @RequestBody ChatRequest request,
            Authentication authentication) {
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        return requireScopedSession(projectId, scope)
                .thenMany(aiChatService.sendMessage(
                        projectId,
                        scope.email(),
                        request,
                        scope.tenantId()))
                .map(chunk -> ServerSentEvent.builder(new ChatStreamChunk(chunk))
                        .event("message")
                        .build());
    }

    @GetMapping("/{projectId}/history")
    @Operation(summary = "Get chat history for a project")
    public Mono<ApiResponse<ChatSessionPage>> getChatHistory(
            @PathVariable String projectId,
            Authentication authentication,
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "50") Integer size) {
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        PageSpec spec = messagePageSpec(page, size);
        return requireScopedSession(projectId, scope)
                .then(aiChatService.getHistory(
                        projectId,
                        scope.email(),
                        scope.tenantId()))
                .map(session -> ChatSessionPage.from(session, spec))
                .map(ApiResponse::success);
    }

    @GetMapping("/{projectId}/sessions")
    @Operation(summary = "List the candidate's AI chat threads")
    public Mono<ApiResponse<PageResponse<ChatSessionSummary>>> getChatSessions(
            @PathVariable String projectId,
            Authentication authentication,
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "20") Integer size,
            @RequestParam(defaultValue = "") String search,
            @RequestParam(defaultValue = "updatedAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDirection) {
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        PageSpec spec = PageSpec.of(
                page,
                size,
                search,
                sortBy,
                sortDirection,
                Map.of(
                        "title", "title",
                        "createdAt", "createdAt",
                        "updatedAt", "updatedAt"),
                "updatedAt",
                Sort.Direction.DESC);
        return requireScopedSession(projectId, scope)
                .then(aiChatService.listSessions(
                        projectId,
                        scope.email(),
                        spec,
                        scope.tenantId()))
                .map(ApiResponse::success);
    }

    @PostMapping("/{projectId}/sessions")
    @Operation(summary = "Start a new AI chat thread")
    public Mono<ApiResponse<ChatSession>> createChatSession(
            @PathVariable String projectId,
            @Valid
            @RequestBody(required = false)
            CreateChatSessionRequest request,
            Authentication authentication) {
        String llmOptionId = request == null ? null : request.llmOptionId();
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        return requireScopedSession(projectId, scope)
                .then(aiChatService.createSession(
                        projectId,
                        scope.email(),
                        llmOptionId,
                        scope.tenantId()))
                .map(ApiResponse::success);
    }

    @GetMapping("/{projectId}/sessions/{chatSessionId}")
    @Operation(summary = "Open one owned AI chat thread")
    public Mono<ApiResponse<ChatSessionPage>> getChatSession(
            @PathVariable String projectId,
            @PathVariable String chatSessionId,
            Authentication authentication,
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "50") Integer size) {
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        PageSpec spec = messagePageSpec(page, size);
        return requireScopedSession(projectId, scope)
                .then(aiChatService.getSession(
                        projectId,
                        scope.email(),
                        chatSessionId,
                        scope.tenantId()))
                .map(session -> ChatSessionPage.from(session, spec))
                .map(ApiResponse::success);
    }

    private static PageSpec messagePageSpec(
            Integer page,
            Integer size) {
        return PageSpec.of(
                page,
                size,
                "",
                "timestamp",
                "desc",
                Map.of("timestamp", "timestamp"),
                "timestamp",
                Sort.Direction.DESC);
    }

    @DeleteMapping("/{projectId}/history")
    @Operation(summary = "Clear chat history for a project")
    public Mono<ApiResponse<Void>> clearHistory(
            @PathVariable String projectId,
            Authentication authentication) {
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        return requireScopedSession(projectId, scope)
                .then(aiChatService.clearHistory(
                        projectId,
                        scope.email(),
                        scope.tenantId()))
                .thenReturn(ApiResponse.successMessage("Chat history cleared"));
    }

    private Mono<Void> requireScopedSession(
            String sessionId,
            CandidateRequestScope scope) {
        return projectSessionService.getAuthorizedCandidateSession(
                sessionId,
                scope.email(),
                scope.projectId(),
                scope.projectAccessId(),
                scope.tenantId()).then();
    }
}
