package com.mutex.project.controller;

import com.mutex.common.dto.ApiResponse;
import com.mutex.common.exception.ApiException;
import com.mutex.config.LocalStorageService;
import com.mutex.execution.model.ExecutionResult;
import com.mutex.project.dto.CreateProjectRequest;
import com.mutex.project.dto.FileContentRequest;
import com.mutex.project.dto.ProjectResponse;
import com.mutex.project.model.Project;
import com.mutex.project.service.ProjectService;
import com.mutex.project.service.ProjectSessionService;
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
public class ProjectController {
    private final ProjectService projectService;
    private final ProjectSessionService projectSessionService;
    private final LocalStorageService localStorageService;
    private final com.mutex.execution.service.TestCaseExecutionService testCaseExecutionService;

    // =================== Template endpoints ===================

    @GetMapping("/api/templates")
    @Operation(summary = "List all public templates")
    public Flux<Project> getTemplates() {
        return projectService.getProjects(true, null);
    }

    @GetMapping("/api/templates/{id}")
    @Operation(summary = "Get template by ID")
    public Mono<ApiResponse<Project>> getTemplate(@PathVariable String id) {
        return projectService.getPublicProjectById(id)
                .map(ApiResponse::success);
    }

    // =================== Practice project session endpoints ===================

    @PostMapping("/api/practice/projects")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a new project session for practice user")
    public Mono<ApiResponse<ProjectResponse>> createProject(
            @Valid @RequestBody CreateProjectRequest request,
            Authentication authentication) {
        String userId = authentication.getName();
        String role = authentication.getAuthorities().stream()
                .findFirst()
                .map(a -> a.getAuthority().replace("ROLE_", ""))
                .orElse("PRACTICE");
        return projectSessionService.createProjectSession(request, userId, role)
                .map(p -> ApiResponse.success("Project session created", p));
    }

    @GetMapping("/api/practice/projects")
    @Operation(summary = "List user's project sessions")
    public Flux<ProjectResponse> getUserProjects(Authentication authentication) {
        return projectSessionService.getUserProjectSessions(authentication.getName());
    }

    @GetMapping("/api/practice/projects/{id}")
    @Operation(summary = "Get project session by ID")
    public Mono<ApiResponse<ProjectResponse>> getProject(
            @PathVariable String id,
            Authentication authentication) {
        return projectSessionService.getProjectSessionById(id, authentication.getName())
                .map(ApiResponse::success);
    }

    @PutMapping("/api/practice/projects/{id}/files/content")
    @Operation(summary = "Update file content in a project session")
    public Mono<ApiResponse<ProjectResponse>> updateFile(
            @PathVariable String id,
            @RequestParam("path") String path,
            @Valid @RequestBody FileContentRequest request,
            Authentication authentication) {
        return projectSessionService.updateFileContent(id, path, request, authentication.getName())
                .map(p -> ApiResponse.success("File updated", p));
    }

    @GetMapping("/api/practice/projects/{id}/files/content")
    @Operation(summary = "Get file content from a project session")
    public Mono<ApiResponse<String>> getFileContent(
            @PathVariable String id,
            @RequestParam("path") String path,
            Authentication authentication) {
        log.info("Requesting file content for path: {}", path);
        return projectSessionService.getFileContent(id, path, authentication.getName())
                .map(content -> ApiResponse.success("File content", content));
    }

    @GetMapping("/api/practice/projects/{id}/tree")
    @Operation(summary = "Get file tree from a project session")
    public Mono<ApiResponse<List<String>>> getFileTree(
            @PathVariable String id,
            Authentication authentication) {
        return projectSessionService.getFileTree(id, authentication.getName())
                .map(tree -> ApiResponse.success("File tree", tree));
    }

    @GetMapping("/api/practice/projects/{id}/download")
    @Operation(summary = "Download project ZIP file")
    public Mono<ResponseEntity<InputStreamResource>> downloadProjectZip(
            @PathVariable String id,
            Authentication authentication) {
        return projectSessionService.getProjectSessionById(id, authentication.getName())
                .map(p -> {
                    if (p.projectS3Key() == null) {
                        throw ApiException.notFound("No S3 key for this project");
                    }
                    try {
                        InputStreamResource resource = new InputStreamResource(localStorageService.getFileStream(p.projectS3Key()));
                        return ResponseEntity.ok()
                                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + id + ".zip\"")
                                .contentType(MediaType.parseMediaType("application/zip"))
                                .body(resource);
                    } catch (Exception e) {
                        throw ApiException.internalError("Failed to read project zip file");
                    }
                });
    }

    @PostMapping("/api/practice/projects/{id}/submit")
    @Operation(summary = "Submit project session for test execution")
    public Mono<ApiResponse<ExecutionResult>> submitProject(
            @PathVariable String id,
            Authentication authentication) {
        return projectSessionService.submitProjectSession(id, authentication.getName())
                .then(testCaseExecutionService.executeTests(id, authentication.getName()))
                .map(result -> ApiResponse.success("Project submitted", result));
    }

    @PutMapping("/api/practice/projects/{id}/timer")
    @Operation(summary = "Update elapsed timer for a project session")
    public Mono<ApiResponse<ProjectResponse>> updateTimer(
            @PathVariable String id,
            @RequestBody Map<String, Long> body,
            Authentication authentication) {
        long elapsed = body.getOrDefault("elapsedSeconds", 0L);
        return projectSessionService.updateTimer(id, elapsed, authentication.getName())
                .map(p -> ApiResponse.success("Timer updated", p));
    }
}
