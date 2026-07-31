package com.mutex.terminal.service;

import com.mutex.common.exception.ApiException;
import com.mutex.common.dto.PageResponse;
import com.mutex.common.pagination.PageSpec;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.project.service.ProjectService;
import com.mutex.terminal.dto.CommandApprovalRequest;
import com.mutex.terminal.handler.TerminalWebSocketHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
@RequiredArgsConstructor
public class TerminalApprovalService {
    private final ProjectService projectService;
    private final ProjectSessionRepository projectSessionRepository;
    private final TerminalWebSocketHandler terminalWebSocketHandler;

    public Mono<PageResponse<CommandApprovalRequest>> getPendingApprovals(
            String projectId,
            String recruiterId,
            PageSpec pageSpec
    ) {
        return getPendingApprovals(
                projectId,
                recruiterId,
                pageSpec,
                null);
    }

    public Mono<PageResponse<CommandApprovalRequest>> getPendingApprovals(
            String projectId,
            String recruiterId,
            PageSpec pageSpec,
            String requestTenantId
    ) {
        return requireProject(
                        projectId,
                        recruiterId,
                        requestTenantId)
                .then(Mono.fromSupplier(
                        () -> PageResponse.slice(
                                terminalWebSocketHandler
                                        .getPendingApprovals(projectId),
                                pageSpec.page(),
                                pageSpec.size())));
    }

    public Mono<PageResponse<CommandApprovalRequest>> getAllPendingApprovals(
            String recruiterId,
            PageSpec pageSpec
    ) {
        return getAllPendingApprovals(
                recruiterId,
                pageSpec,
                null);
    }

    public Mono<PageResponse<CommandApprovalRequest>> getAllPendingApprovals(
            String recruiterId,
            PageSpec pageSpec,
            String requestTenantId
    ) {
        return Flux.fromIterable(
                        terminalWebSocketHandler.getAllPendingApprovals())
                .concatMap(request -> requireProject(
                                request.projectId(),
                                recruiterId,
                                requestTenantId)
                        .thenReturn(request)
                        .onErrorResume(ApiException.class, ignored ->
                                Mono.empty()))
                .collectList()
                .map(items -> PageResponse.slice(
                        items,
                        pageSpec.page(),
                        pageSpec.size()));
    }

    public Mono<Void> respondToApproval(
            String sessionId,
            boolean approved,
            String recruiterId
    ) {
        return respondToApproval(
                sessionId,
                approved,
                recruiterId,
                null);
    }

    public Mono<Void> respondToApproval(
            String sessionId,
            boolean approved,
            String recruiterId,
            String requestTenantId
    ) {
        return (requestTenantId == null || requestTenantId.isBlank()
                ? projectSessionRepository.findById(sessionId)
                : projectSessionRepository.findByIdAndTenantId(
                        sessionId,
                        requestTenantId))
                .switchIfEmpty(Mono.error(ApiException.notFound(
                        "Candidate session not found")))
                .flatMap(projectSession -> requireProject(
                        projectSession.getProjectId(),
                        recruiterId,
                        requestTenantId))
                .then(Mono.fromCallable(
                        () -> terminalWebSocketHandler.respondToCommand(
                                sessionId,
                                approved)))
                .flatMap(responded -> responded
                        ? Mono.empty()
                        : Mono.error(ApiException.conflict(
                                "This command approval is no longer pending")));
    }

    private Mono<com.mutex.project.model.Project> requireProject(
            String projectId,
            String recruiterId,
            String requestTenantId) {
        return requestTenantId == null || requestTenantId.isBlank()
                ? projectService.getProjectById(projectId, recruiterId)
                : projectService.getProjectById(
                        projectId,
                        recruiterId,
                        requestTenantId);
    }
}
