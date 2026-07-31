package com.mutex.project.controller;

import com.mutex.auth.security.CandidateRequestScope;
import com.mutex.common.dto.ApiResponse;
import com.mutex.common.dto.PageResponse;
import com.mutex.common.exception.ApiException;
import com.mutex.common.pagination.PageSpec;
import com.mutex.execution.model.ExecutionResult;
import com.mutex.project.dto.CreateProjectRequest;
import com.mutex.project.dto.FileContentRequest;
import com.mutex.project.dto.ProjectResponse;
import com.mutex.project.service.ProjectSessionService;
import com.mutex.storage.R2StorageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@Slf4j
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "Projects", description = "Project and template management")
@PreAuthorize("hasRole('CANDIDATE')")
public class ProjectController {
    private final ProjectSessionService projectSessionService;
    private final R2StorageService r2StorageService;
    private final com.mutex.execution.service.TestCaseExecutionService testCaseExecutionService;

    // Candidate sessions exist only after recruiter invitation and OTP verification.
    @PostMapping("/api/candidate/projects")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create or resume an invited candidate project session")
    public Mono<ApiResponse<ProjectResponse>> createProject(
            @Valid @RequestBody CreateProjectRequest request,
            Authentication authentication) {
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        scope.requireProject(request.projectId());
        return projectSessionService.createCandidateProjectSession(
                        request,
                        scope.email(),
                        "CANDIDATE",
                        scope.projectId(),
                        scope.projectAccessId(),
                        scope.tenantId())
                .map(p -> ApiResponse.success("Project session created", p));
    }

    @GetMapping("/api/candidate/projects")
    @Operation(summary = "List candidate project sessions")
    public Mono<ApiResponse<PageResponse<ProjectResponse>>> getUserProjects(
            Authentication authentication,
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "20") Integer size,
            @RequestParam(defaultValue = "") String search,
            @RequestParam(defaultValue = "createdAt") String sortBy,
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
                        "createdAt", "createdAt",
                        "updatedAt", "updatedAt",
                        "status", "status"),
                "createdAt",
                Sort.Direction.DESC);
        return projectSessionService.getUserProjectSessions(
                        scope.email(),
                        scope.projectId(),
                        scope.projectAccessId(),
                        spec,
                        scope.tenantId())
                .map(ApiResponse::success);
    }

    @GetMapping("/api/candidate/projects/{id}")
    @Operation(summary = "Get project session by ID")
    public Mono<ApiResponse<ProjectResponse>> getProject(
            @PathVariable String id,
            Authentication authentication) {
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        return projectSessionService.getProjectSessionById(
                        id,
                        scope.email(),
                        scope.projectId(),
                        scope.projectAccessId(),
                        scope.tenantId())
                .map(ApiResponse::success);
    }

    @PutMapping("/api/candidate/projects/{id}/files/content")
    @Operation(summary = "Update file content in a project session")
    public Mono<ApiResponse<ProjectResponse>> updateFile(
            @PathVariable String id,
            @RequestParam("path") String path,
            @Valid @RequestBody FileContentRequest request,
            Authentication authentication) {
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        return projectSessionService.updateFileContent(
                        id,
                        path,
                        request,
                        scope.email(),
                        scope.projectId(),
                        scope.projectAccessId(),
                        scope.tenantId())
                .map(p -> ApiResponse.success("File updated", p));
    }

    @GetMapping("/api/candidate/projects/{id}/files/content")
    @Operation(summary = "Get file content from a project session")
    public Mono<ApiResponse<String>> getFileContent(
            @PathVariable String id,
            @RequestParam("path") String path,
        Authentication authentication) {
        log.info("Requesting file content for path: {}", path);
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        return projectSessionService.getFileContent(
                        id,
                        path,
                        scope.email(),
                        scope.projectId(),
                        scope.projectAccessId(),
                        scope.tenantId())
                .map(content -> ApiResponse.success("File content", content));
    }

    @GetMapping("/api/candidate/projects/{id}/tree")
    @Operation(summary = "Get file tree from a project session")
    public Mono<ApiResponse<PageResponse<String>>> getFileTree(
            @PathVariable String id,
            Authentication authentication,
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "100") Integer size) {
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        PageSpec spec = PageSpec.of(
                page,
                size,
                "",
                "path",
                "asc",
                Map.of("path", "path"),
                "path",
                Sort.Direction.ASC);
        return projectSessionService.getFileTree(
                        id,
                        scope.email(),
                        spec,
                        scope.projectId(),
                        scope.projectAccessId(),
                        scope.tenantId())
                .map(tree -> ApiResponse.success("File tree", tree));
    }

    @GetMapping("/api/candidate/projects/{id}/download")
    @Operation(summary = "Download project ZIP file")
    public Mono<ResponseEntity<InputStreamResource>> downloadProjectZip(
            @PathVariable String id,
            Authentication authentication) {
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        return projectSessionService.getProjectSessionById(
                        id,
                        scope.email(),
                        scope.projectId(),
                        scope.projectAccessId(),
                        scope.tenantId())
                .flatMap(p -> {
                    if (p.projectArchiveKey() == null) {
                        throw ApiException.notFound(
                                "No R2 archive key for this project");
                    }
                    return r2StorageService
                            .openObject(p.projectArchiveKey(), null)
                            .map(storedObject -> {
                                InputStreamResource resource =
                                        new InputStreamResource(
                                                storedObject.stream());
                                return ResponseEntity.ok()
                                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + id + ".zip\"")
                                .contentLength(storedObject.contentLength())
                                .contentType(MediaType.parseMediaType("application/zip"))
                                .body(resource);
                            });
                });
    }

    @PostMapping("/api/candidate/projects/{id}/submit")
    @Operation(summary = "Submit project session for test execution")
    public Mono<ApiResponse<ExecutionResult>> submitProject(
            @PathVariable String id,
            Authentication authentication) {
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        String candidateEmail = scope.email();
        return testCaseExecutionService.executeTests(
                        id,
                        candidateEmail,
                        scope.tenantId())
                .flatMap(result -> projectSessionService.submitProjectSession(
                                id,
                                candidateEmail,
                                scope.projectId(),
                                scope.projectAccessId(),
                                scope.tenantId(),
                                result)
                        .thenReturn(result))
                .map(result -> ApiResponse.success(
                        "Tests completed",
                        result));
    }

    @PostMapping("/api/candidate/projects/{id}/timeout")
    @Operation(summary = "Auto-submit and stop a candidate session when its timer ends")
    public Mono<ApiResponse<ProjectResponse>> completeTimedOutProject(
            @PathVariable String id,
            Authentication authentication) {
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        return projectSessionService.completeTimedOutSession(
                        id,
                        scope.email(),
                        scope.projectId(),
                        scope.projectAccessId(),
                        scope.tenantId())
                .map(project -> ApiResponse.success(
                        "Interview ended and submitted automatically",
                        project));
    }

    @PostMapping("/api/candidate/projects/{id}/finish")
    @Operation(summary = "Finish an active project session")
    public Mono<ApiResponse<ProjectResponse>> finishProject(
            @PathVariable String id,
            Authentication authentication) {
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        return projectSessionService.finishProjectSession(
                        id,
                        scope.email(),
                        scope.projectId(),
                        scope.projectAccessId(),
                        scope.tenantId())
                .map(project -> ApiResponse.success(
                        "Test finished",
                        project));
    }

    @PutMapping("/api/candidate/projects/{id}/timer")
    @Operation(summary = "Update elapsed timer for a project session")
    public Mono<ApiResponse<ProjectResponse>> updateTimer(
            @PathVariable String id,
            @RequestBody Map<String, Long> body,
        Authentication authentication) {
        long elapsed = body.getOrDefault("elapsedSeconds", 0L);
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        return projectSessionService.updateTimer(
                        id,
                        elapsed,
                        scope.email(),
                        scope.projectId(),
                        scope.projectAccessId(),
                        scope.tenantId())
                .map(p -> ApiResponse.success("Timer updated", p));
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

    private Mono<Void> requireScopedSessionMetadata(
            String sessionId,
            CandidateRequestScope scope) {
        return projectSessionService.getScopedCandidateSessionMetadata(
                sessionId,
                scope.email(),
                scope.projectId(),
                scope.projectAccessId(),
                scope.tenantId()).then();
    }
}
