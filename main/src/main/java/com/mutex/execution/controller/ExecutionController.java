package com.mutex.execution.controller;

import com.mutex.common.dto.ApiResponse;
import com.mutex.execution.model.ExecutionResult;
import com.mutex.execution.service.TestCaseExecutionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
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
public class ExecutionController {
    private final TestCaseExecutionService testCaseExecutionService;

    @PostMapping("/projects/{projectId}/run")
    @Operation(summary = "Run all test cases for a project")
    public Mono<ApiResponse<ExecutionResult>> runTests(
            @PathVariable String projectId,
            Authentication authentication) {
        log.info("Running tests for project {} by user {}", projectId, authentication.getName());
        return testCaseExecutionService.executeTests(projectId, authentication.getName())
                .map(result -> ApiResponse.success("Tests executed", result));
    }
}
