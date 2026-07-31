package com.mutex.execution.controller;

import com.mutex.auth.security.CandidateRequestScope;
import com.mutex.common.dto.ApiResponse;
import com.mutex.execution.model.ExecutionResult;
import com.mutex.execution.service.TestCaseExecutionService;
import com.mutex.project.service.ProjectSessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/execution")
@RequiredArgsConstructor
@Slf4j
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "Execution", description = "Test case execution")
@PreAuthorize("hasRole('CANDIDATE')")
public class ExecutionController {
    private final TestCaseExecutionService testCaseExecutionService;
    private final ProjectSessionService projectSessionService;

    @PostMapping("/projects/{projectId}/run")
    @Operation(summary = "Run all test cases for a project")
    public Mono<ApiResponse<ExecutionResult>> runTests(
            @PathVariable String projectId,
            Authentication authentication) {
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        log.info(
                "Running tests for candidate session {}",
                projectId);
        return projectSessionService.getAuthorizedCandidateSession(
                        projectId,
                        scope.email(),
                        scope.projectId(),
                        scope.projectAccessId(),
                        scope.tenantId())
                .then(testCaseExecutionService.executeTests(
                        projectId,
                        scope.email(),
                        scope.tenantId()))
                .map(result -> ApiResponse.success("Tests executed", result));
    }
}
