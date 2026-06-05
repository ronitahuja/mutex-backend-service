package com.mutex.recruiter.controller;

import com.mutex.common.dto.ApiResponse;
import com.mutex.recruiter.dto.CreateRecruiterProjectRequest;
import com.mutex.recruiter.dto.LLMSettingsRequest;
import com.mutex.recruiter.dto.RecordingChunkRequest;
import com.mutex.recruiter.dto.ShareProjectRequest;
import com.mutex.recruiter.model.ProjectAccess;
import com.mutex.project.model.Project;
import com.mutex.recruiter.model.ScreenRecording;
import com.mutex.recruiter.model.UserLLMSettings;
import com.mutex.project.service.ProjectGeneratorService;
import com.mutex.project.service.ProjectService;
import com.mutex.recruiter.service.ScreenRecordingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/recruiter")
@RequiredArgsConstructor
@Slf4j
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "Recruiter Dashboard", description = "Endpoints for recruiters to manage coding challenges")
public class RecruiterController {

    private final ProjectService projectService;
    private final ProjectGeneratorService projectGeneratorService;
    private final ScreenRecordingService screenRecordingService;
    private final com.mutex.config.LocalStorageService localStorageService;

    @PostMapping("/projects/generate")
    @Operation(summary = "Generate a project using AI based on description")
    public Mono<ApiResponse<Project>> generateProject(
            @RequestBody Map<String, String> request,
            Authentication authentication) {
        String description = request.get("description");
        String dockerImage = request.get("dockerImage");
        String difficulty = request.get("difficulty");
        String category = request.get("category");
        String language = request.get("language");
        // isPublic = false, ownerId = authentication.getName() for Recruiters
        return projectGeneratorService.generateProject(description, dockerImage, difficulty, category, language, false, authentication.getName())
                .map(ApiResponse::success);
    }

    @PostMapping("/projects")
    @Operation(summary = "Create a new custom project manually")
    public Mono<ApiResponse<Project>> createProject(
            @Valid @RequestBody CreateRecruiterProjectRequest request,
            Authentication authentication) {
        return projectService.createProject(request, false, authentication.getName())
                .map(ApiResponse::success);
    }

    @GetMapping("/projects")
    @Operation(summary = "Get all projects for the logged-in recruiter")
    public Mono<ApiResponse<List<Project>>> getProjects(Authentication authentication) {
        return projectService.getProjects(false, authentication.getName())
            .collectList()
            .map(ApiResponse::success);
    }

    @GetMapping("/projects/{projectId}")
    @Operation(summary = "Get project details by ID")
    public Mono<ApiResponse<Project>> getProject(
            @PathVariable String projectId,
            Authentication authentication) {
        return projectService.getProjectById(projectId, false, authentication.getName())
                .map(ApiResponse::success);
    }

    @PutMapping("/projects/{projectId}")
    @Operation(summary = "Update an existing project")
    public Mono<ApiResponse<Project>> updateProject(
            @PathVariable String projectId,
            @Valid @RequestBody CreateRecruiterProjectRequest request,
            Authentication authentication) {
        return projectService.updateProject(projectId, request, false, authentication.getName())
                .map(ApiResponse::success);
    }

    @PostMapping(value = "/projects/{projectId}/upload", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload project files as ZIP")
    public Mono<ApiResponse<Map<String, String>>> uploadProjectFiles(
            @PathVariable String projectId,
            @RequestPart("file") org.springframework.http.codec.multipart.FilePart file,
            Authentication authentication) {
        return localStorageService.saveProjectZip(projectId, file)
                .flatMap(key ->
                    projectService.getProjectById(projectId, false, authentication.getName())
                        .flatMap(existing -> {
                            existing.setS3Key(key);
                            return projectService.saveProject(existing);
                        })
                        .thenReturn(ApiResponse.success("Files uploaded", Map.of("key", key)))
                );
    }

    @GetMapping("/projects/{projectId}/files-tree")
    @Operation(summary = "Get project files tree")
    public Mono<ApiResponse<List<String>>> getProjectFilesTree(@PathVariable String projectId) {
        String key = "projects/" + projectId + ".zip";
        List<String> tree = localStorageService.getZipFileTree(key);
        return Mono.just(ApiResponse.success("File tree retrieved", tree));
    }

    @GetMapping("/projects/{projectId}/file-content")
    @Operation(summary = "Get project file content")
    public Mono<ApiResponse<String>> getProjectFileContent(
            @PathVariable String projectId,
            @RequestParam String path) {
        String key = "projects/" + projectId + ".zip";
        String content = localStorageService.getZipFileContent(key, path);
        if (content == null) {
            return Mono.just(ApiResponse.success("Not found or binary file", ""));
        }
        return Mono.just(ApiResponse.success("File content", content));
    }

    @PutMapping("/projects/{projectId}/testcases/{tcId}")
    @Operation(summary = "Create or update testcase")
    public Mono<ApiResponse<Project>> upsertTestCase(
            @PathVariable String projectId, @PathVariable String tcId,
            @RequestBody Map<String, Object> testCase,
            Authentication authentication) {
        return projectService.getProjectById(projectId, false, authentication.getName())
                .flatMap(t -> {
                    Map<String, Object> tcs = t.getTestCases();
                    if (tcs == null) tcs = new java.util.HashMap<>();
                    testCase.put("id", tcId);
                    tcs.put(tcId, testCase);
                    t.setTestCases(tcs);
                    return projectService.saveProject(t);
                })
                .map(saved -> ApiResponse.success("Test case saved", saved));
    }

    @DeleteMapping("/projects/{projectId}/testcases/{tcId}")
    @Operation(summary = "Delete testcase")
    public Mono<ApiResponse<Project>> deleteTestCase(
            @PathVariable String projectId, @PathVariable String tcId,
            Authentication authentication) {
        return projectService.getProjectById(projectId, false, authentication.getName())
                .flatMap(t -> {
                    if (t.getTestCases() != null) t.getTestCases().remove(tcId);
                    return projectService.saveProject(t);
                })
                .map(saved -> ApiResponse.success("Test case deleted", saved));
    }

    @PostMapping("/projects/{projectId}/share")
    @Operation(summary = "Share project with candidates")
    public Mono<ApiResponse<Void>> shareProject(
            @PathVariable String projectId,
            @Valid @RequestBody ShareProjectRequest request,
            Authentication authentication) {
        return projectService.shareProject(projectId, request, authentication.getName())
                .thenReturn(ApiResponse.<Void>successMessage("Project shared successfully"));
    }

    @GetMapping("/projects/{projectId}/access")
    @Operation(summary = "Get access list for a project")
    public Mono<ApiResponse<List<ProjectAccess>>> getProjectAccess(
            @PathVariable String projectId,
            Authentication authentication) {
        return projectService.getProjectUsers(projectId, authentication.getName())
            .collectList()
            .map(ApiResponse::success);
    }

    @PutMapping("/projects/{projectId}/access/{email}/revoke")
    @Operation(summary = "Revoke access for a candidate")
    public Mono<ApiResponse<Void>> revokeAccess(
            @PathVariable String projectId,
            @PathVariable String email,
            Authentication authentication) {
        return projectService.revokeAccess(projectId, email, authentication.getName())
                .thenReturn(ApiResponse.<Void>successMessage("Access revoked successfully"));
    }

    @GetMapping("/projects/{projectId}/settings/llm/{email}")
    @Operation(summary = "Get user LLM settings")
    public Mono<ApiResponse<UserLLMSettings>> getLLMSettings(
            @PathVariable String projectId,
            @PathVariable String email,
            Authentication authentication) {
        return projectService.getLLMSettings(projectId, email, authentication.getName())
                .map(ApiResponse::success);
    }

    @PostMapping("/projects/{projectId}/settings/llm/{email}")
    @Operation(summary = "Update user LLM settings")
    public Mono<ApiResponse<UserLLMSettings>> updateLLMSettings(
            @PathVariable String projectId,
            @PathVariable String email,
            @Valid @RequestBody LLMSettingsRequest request,
            Authentication authentication) {
        return projectService.saveLLMSettings(projectId, email, request, authentication.getName())
                .map(ApiResponse::success);
    }

    @GetMapping("/projects/{projectId}/recordings/{email}")
    @Operation(summary = "Get screen recording info for a candidate")
    public Mono<ApiResponse<ScreenRecording>> getRecordingInfo(
            @PathVariable String projectId,
            @PathVariable String email,
            Authentication authentication) {
        return projectService.getRecordingInfo(projectId, email, authentication.getName())
                .map(ApiResponse::success);
    }

    @PostMapping("/projects/{projectId}/recordings/chunk")
    @Operation(summary = "Save recording chunk metadata")
    public Mono<ApiResponse<Map<String, Object>>> saveRecordingChunk(
            @PathVariable String projectId,
            @Valid @RequestBody RecordingChunkRequest request,
            Authentication authentication) {
        return projectService.saveRecordingChunk(projectId, request, authentication.getName())
                .map(ApiResponse::success);
    }
    
    @GetMapping("/recordings/upload-url")
    @Operation(summary = "Generate upload URL for recording chunk")
    public Mono<ApiResponse<Map<String, String>>> generateUploadUrl(
            @RequestParam String projectId,
            @RequestParam String userEmail,
            @RequestParam String chunkId,
            Authentication authentication) {
        return screenRecordingService.generateUploadUrl(projectId, userEmail, chunkId)
                .map(ApiResponse::success);
    }

    @GetMapping("/recordings/view-url")
    @Operation(summary = "Generate view URL for recording chunk")
    public Mono<ApiResponse<Map<String, String>>> generateViewUrl(
            @RequestParam String s3Key,
            Authentication authentication) {
        return screenRecordingService.generateViewUrl(s3Key)
                .map(ApiResponse::success);
    }

    @PostMapping("/recordings/complete")
    @Operation(summary = "Complete recording")
    public Mono<ApiResponse<ScreenRecording>> completeRecording(
            @RequestParam String projectId,
            @RequestParam String userEmail,
            Authentication authentication) {
        return screenRecordingService.completeRecording(projectId, userEmail)
                .map(ApiResponse::success);
    }

    @DeleteMapping("/projects/{projectId}")
    @Operation(summary = "Delete a project and all associated data (candidates, recordings, access links)")
    public Mono<ApiResponse<Void>> deleteProject(
            @PathVariable String projectId,
            Authentication authentication) {
        return projectService.deleteProject(projectId, false, authentication.getName())
                .thenReturn(ApiResponse.<Void>successMessage("Project and all associated data deleted"));
    }
}
