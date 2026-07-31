package com.mutex.terminal.controller;

import com.mutex.auth.security.TenantRequestScope;
import com.mutex.common.dto.ApiResponse;
import com.mutex.common.dto.PageResponse;
import com.mutex.common.pagination.PageSpec;
import com.mutex.terminal.dto.CommandApprovalRequest;
import com.mutex.terminal.service.TerminalApprovalService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.access.prepost.PreAuthorize;
import reactor.core.publisher.Mono;

import java.util.Map;
import org.springframework.data.domain.Sort;

@RestController
@RequestMapping("/api/terminal")
@RequiredArgsConstructor
@PreAuthorize("hasRole('RECRUITER')")
public class TerminalController {

    private final TerminalApprovalService terminalApprovalService;

    @PostMapping("/{sessionId}/approve-command")
    public Mono<ApiResponse<Void>> approveCommand(
            @PathVariable String sessionId,
            @RequestParam boolean approved,
            Authentication authentication) {

        return terminalApprovalService.respondToApproval(
                        sessionId,
                        approved,
                        authentication.getName(),
                        TenantRequestScope.requireTenantId(authentication))
                .thenReturn(ApiResponse.successMessage(
                        approved ? "Command approved" : "Command rejected"));
    }

    @GetMapping("/approvals/{projectId}")
    public Mono<ApiResponse<PageResponse<CommandApprovalRequest>>> getPendingApprovals(
            @PathVariable String projectId,
            Authentication authentication,
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "50") Integer size) {
        return terminalApprovalService.getPendingApprovals(
                        projectId,
                        authentication.getName(),
                        approvalPageSpec(page, size),
                        TenantRequestScope.requireTenantId(authentication))
                .map(ApiResponse::success);
    }

    @GetMapping("/approvals")
    public Mono<ApiResponse<PageResponse<CommandApprovalRequest>>> getAllPendingApprovals(
            Authentication authentication,
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "50") Integer size) {
        return terminalApprovalService.getAllPendingApprovals(
                        authentication.getName(),
                        approvalPageSpec(page, size),
                        TenantRequestScope.requireTenantId(authentication))
                .map(ApiResponse::success);
    }

    private static PageSpec approvalPageSpec(
            Integer page,
            Integer size) {
        return PageSpec.of(
                page,
                size,
                "",
                "requestedAt",
                "asc",
                Map.of("requestedAt", "requestedAt"),
                "requestedAt",
                Sort.Direction.ASC);
    }
}
