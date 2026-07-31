package com.mutex.recruiter.controller;

import com.mutex.auth.security.TenantRequestScope;
import com.mutex.common.dto.ApiResponse;
import com.mutex.recruiter.dto.McpServerResponse;
import com.mutex.recruiter.dto.McpServerSaveRequest;
import com.mutex.recruiter.dto.McpToolDto;
import com.mutex.recruiter.service.RecruiterMcpServerService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.List;

@RestController
@RequestMapping("/api/recruiter/mcp-servers")
@RequiredArgsConstructor
@PreAuthorize("hasRole('RECRUITER')")
public class RecruiterMcpServerController {
    private final RecruiterMcpServerService service;

    @GetMapping
    public Mono<ApiResponse<List<McpServerResponse>>> list(
            Authentication authentication) {
        return service.list(
                        TenantRequestScope.requireTenantId(authentication),
                        authentication.getName())
                .collectList()
                .map(ApiResponse::success);
    }

    @PostMapping
    public Mono<ApiResponse<McpServerResponse>> create(
            @Valid @RequestBody McpServerSaveRequest request,
            Authentication authentication) {
        return service.create(
                        request,
                        TenantRequestScope.requireTenantId(authentication),
                        authentication.getName())
                .map(ApiResponse::success);
    }

    @PutMapping("/{serverId}")
    public Mono<ApiResponse<McpServerResponse>> update(
            @PathVariable String serverId,
            @Valid @RequestBody McpServerSaveRequest request,
            Authentication authentication) {
        return service.update(
                        serverId,
                        request,
                        TenantRequestScope.requireTenantId(authentication),
                        authentication.getName())
                .map(ApiResponse::success);
    }

    @PostMapping("/{serverId}/discover")
    public Mono<ApiResponse<List<McpToolDto>>> discover(
            @PathVariable String serverId,
            Authentication authentication) {
        return service.discoverSaved(
                        serverId,
                        TenantRequestScope.requireTenantId(authentication),
                        authentication.getName())
                .map(ApiResponse::success);
    }

    @DeleteMapping("/{serverId}")
    public Mono<ApiResponse<Void>> delete(
            @PathVariable String serverId,
            Authentication authentication) {
        return service.delete(
                        serverId,
                        TenantRequestScope.requireTenantId(authentication),
                        authentication.getName())
                .thenReturn(ApiResponse.successMessage(
                        "MCP server removed"));
    }
}
