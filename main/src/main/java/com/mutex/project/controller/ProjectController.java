package com.mutex.project.controller;
import com.mutex.common.exception.ApiException;
import com.mutex.common.dto.ApiResponse;
import com.mutex.project.dto.CreateProjectRequest;
import com.mutex.project.dto.FileContentRequest;
import com.mutex.project.dto.ProjectResponse;
import com.mutex.project.model.Template;
import com.mutex.config.LocalStorageService;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import com.mutex.project.service.ProjectService;
import com.mutex.project.service.TemplateService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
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
    private final TemplateService templateService;
    private final LocalStorageService localStorageService;

    // =================== Template endpoints ===================

    @GetMapping("/api/templates")
    @Operation(summary = "List all templates with optional filters")
    public Flux<Template> getTemplates(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String language,
            @RequestParam(required = false) String difficulty) {
        return templateService.getTemplatesByFilter(category, language, difficulty);
    }

    @GetMapping("/api/templates/{id}")
    @Operation(summary = "Get template by ID")
    public Mono<ApiResponse<Template>> getTemplate(@PathVariable String id) {
        return templateService.getTemplateById(id)
            .map(ApiResponse::success);
    }

    // =================== Practice project endpoints ===================

    @PostMapping("/api/practice/projects")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a new project for practice user")
    public Mono<ApiResponse<ProjectResponse>> createProject(
            @Valid @RequestBody CreateProjectRequest request,
            Authentication authentication) {
        String userId = authentication.getName();
        String role = authentication.getAuthorities().stream()
            .findFirst()
            .map(a -> a.getAuthority().replace("ROLE_", ""))
            .orElse("PRACTICE");
        return projectService.createProject(request, userId, role)
            .map(p -> ApiResponse.success("Project created", p));
    }

    @GetMapping("/api/practice/projects")
    @Operation(summary = "List user's projects")
    public Flux<ProjectResponse> getUserProjects(Authentication authentication) {
        return projectService.getUserProjects(authentication.getName());
    }

    @GetMapping("/api/practice/projects/{id}")
    @Operation(summary = "Get project by ID")
    public Mono<ApiResponse<ProjectResponse>> getProject(
            @PathVariable String id,
            Authentication authentication) {
        return projectService.getProjectById(id, authentication.getName())
            .map(ApiResponse::success);
    }

    @PutMapping("/api/practice/projects/{id}/files/content")
    @Operation(summary = "Update file content in a project")
    public Mono<ApiResponse<ProjectResponse>> updateFile(
            @PathVariable String id,
            @RequestParam("path") String path,
            @Valid @RequestBody FileContentRequest request,
            Authentication authentication) {
        return projectService.updateFileContent(id, path, request, authentication.getName())
            .map(p -> ApiResponse.success("File updated", p));
    }

    @GetMapping("/api/practice/projects/{id}/files/content")
    @Operation(summary = "Get file content from a project")
    public Mono<ApiResponse<String>> getFileContent(
            @PathVariable String id,
            @RequestParam("path") String path,
            Authentication authentication) {
        log.info("Requesting file content for path: {}", path);
        return projectService.getFileContent(id, path, authentication.getName())
            .map(content -> ApiResponse.success(content));
    }

    @GetMapping("/api/practice/projects/{id}/tree")
    @Operation(summary = "Get file tree from a project")
    public Mono<ApiResponse<List<String>>> getFileTree(
            @PathVariable String id,
            Authentication authentication) {
        return projectService.getFileTree(id, authentication.getName())
            .map(tree -> ApiResponse.success(tree));
    }

    @GetMapping("/api/practice/projects/{id}/download")
    @Operation(summary = "Download project ZIP file")
    public Mono<ResponseEntity<InputStreamResource>> downloadProjectZip(
            @PathVariable String id,
            Authentication authentication) {
        return projectService.getProjectById(id, authentication.getName())
            .map(p -> {
                if (p.s3Key() == null) {
                    throw ApiException.notFound("No S3 key for this project");
                }
                try {
                    InputStreamResource resource = new InputStreamResource(localStorageService.getFileStream(p.s3Key()));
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
    @Operation(summary = "Submit project for test execution")
    public Mono<ApiResponse<ProjectResponse>> submitProject(
            @PathVariable String id,
            Authentication authentication) {
        return projectService.submitProject(id, authentication.getName())
            .map(p -> ApiResponse.success("Project submitted", p));
    }

    @PutMapping("/api/practice/projects/{id}/timer")
    @Operation(summary = "Update elapsed timer for a project")
    public Mono<ApiResponse<ProjectResponse>> updateTimer(
            @PathVariable String id,
            @RequestBody Map<String, Long> body,
            Authentication authentication) {
        long elapsed = body.getOrDefault("elapsedSeconds", 0L);
        return projectService.updateTimer(id, elapsed, authentication.getName())
            .map(p -> ApiResponse.success("Timer updated", p));
    }
}
