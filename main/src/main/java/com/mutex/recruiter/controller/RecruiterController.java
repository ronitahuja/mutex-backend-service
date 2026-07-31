package com.mutex.recruiter.controller;

import com.mutex.auth.security.CandidateRequestScope;
import com.mutex.auth.security.TenantRequestScope;
import com.mutex.common.dto.ApiResponse;
import com.mutex.common.dto.PageResponse;
import com.mutex.common.pagination.PageSpec;
import com.mutex.common.pagination.ReactivePageService;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.project.service.ProjectGeneratorService;
import com.mutex.project.service.ProjectService;
import com.mutex.project.service.ProjectSessionService;
import com.mutex.ai.service.CodeIndexingService;
import com.mutex.recruiter.dto.CreateRecruiterProjectRequest;
import com.mutex.recruiter.dto.LlmCredentialResponse;
import com.mutex.recruiter.dto.ProjectAccessResponse;
import com.mutex.recruiter.dto.ShareProjectRequest;
import com.mutex.recruiter.model.ScreenRecording;
import com.mutex.recruiter.service.ScreenRecordingService;
import com.mutex.storage.R2StorageService;
import com.mutex.terminal.handler.ScreenStreamWebSocketHandler;
import com.mutex.terminal.service.ProjectImageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/recruiter")
@RequiredArgsConstructor
@Slf4j
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "Recruiter Dashboard", description = "Endpoints for recruiters to manage coding challenges")
@PreAuthorize("hasRole('RECRUITER')")
public class RecruiterController {
    private static final int MAX_RECORDING_PART_INDEX = 20_000;
    private static final int MAX_PROJECT_PATH_LENGTH = 1_024;

    private final com.mutex.ai.service.LlmModelFetchService llmModelFetchService;
    private final com.mutex.ai.service.mcp.McpService mcpService;
    private final CodeIndexingService codeIndexingService;
    private final ProjectService projectService;
    private final ProjectGeneratorService projectGeneratorService;
    private final ScreenRecordingService screenRecordingService;
    private final R2StorageService r2StorageService;
    private final ProjectImageService projectImageService;
    private final ProjectSessionRepository projectSessionRepository;
    private final ProjectSessionService projectSessionService;
    private final ScreenStreamWebSocketHandler screenStreamWebSocketHandler;
    private final ReactivePageService reactivePageService;

    @PostMapping("/llm/models/fetch")
    @Operation(summary = "Fetch available models from LLM provider")
    public Mono<ApiResponse<List<com.mutex.recruiter.dto.LlmModelDto>>> fetchModels(
            @Valid @RequestBody com.mutex.recruiter.dto.FetchModelsRequest request) {
        return llmModelFetchService.fetchModels(request.getProvider(), request.getApiKey(), request.getEndpoint())
                .map(ApiResponse::success);
    }

    @PostMapping("/llm/tools/discover")
    @Operation(summary = "Validate an MCP configuration and list its tools")
    public Mono<ApiResponse<List<com.mutex.recruiter.dto.McpToolDto>>> discoverMcpTools(
            @Valid @RequestBody com.mutex.recruiter.dto.McpToolsRequest request) {
        return mcpService.discoverTools(request.mcpConfig())
                .map(ApiResponse::success);
    }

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
        String apiKey = request.get("apiKey");
        String model = request.get("model");
        return projectGeneratorService.generateProject(
                        description,
                        dockerImage,
                        difficulty,
                        category,
                        language,
                        authentication.getName(),
                        apiKey,
                        model,
                        tenantId(authentication))
                .map(ApiResponse::success);
    }

    @PostMapping("/projects")
    @Operation(summary = "Create a new custom project manually")
    public Mono<ApiResponse<Project>> createProject(
            @Valid @RequestBody CreateRecruiterProjectRequest request,
            Authentication authentication) {
        String recruiterId = authentication.getName();
        return projectService.createProject(
                        request,
                        recruiterId,
                        tenantId(authentication))
                .map(ApiResponse::success);
    }

    @PostMapping("/projects/draft")
    @Operation(summary = "Create an empty resumable challenge draft")
    public Mono<ApiResponse<Project>> createDraft(
            Authentication authentication) {
        return projectService.createDraft(
                        authentication.getName(),
                        tenantId(authentication))
                .map(project -> ApiResponse.success(
                        "Challenge draft created",
                        project));
    }

    @GetMapping("/projects")
    @Operation(summary = "Get all projects for the logged-in recruiter")
    public Mono<ApiResponse<PageResponse<Project>>> getProjects(
            Authentication authentication,
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "20") Integer size,
            @RequestParam(defaultValue = "") String search,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDirection,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String difficulty,
            @RequestParam(required = false) String category) {
        log.info("Fetching recruiter projects for user: {}", authentication.getName());
        PageSpec spec = PageSpec.of(
                page,
                size,
                search,
                sortBy,
                sortDirection,
                Map.of(
                        "name", "name",
                        "status", "status",
                        "difficulty", "difficulty",
                        "category", "category",
                        "createdAt", "createdAt",
                        "updatedAt", "updatedAt"),
                "createdAt",
                Sort.Direction.DESC);
        Query query = new Query(new Criteria().andOperator(
                Criteria.where("active").is(1),
                Criteria.where("tenantId")
                        .is(TenantRequestScope.requireTenantId(
                                authentication)),
                Criteria.where("ownerId")
                        .is(authentication.getName())));
        if (!spec.search().isBlank()) {
            query.addCriteria(new Criteria().orOperator(
                    Criteria.where("name").regex(spec.searchPattern()),
                    Criteria.where("description")
                            .regex(spec.searchPattern()),
                    Criteria.where("tags").regex(spec.searchPattern()),
                    Criteria.where("languages").regex(spec.searchPattern())));
        }
        addExactFilter(query, "status", status);
        addExactFilter(query, "difficulty", difficulty);
        addExactFilter(query, "category", category);
        return reactivePageService.find(query, spec, Project.class)
                .map(ApiResponse::success);
    }

    @GetMapping("/projects/{projectId}")
    @Operation(summary = "Get project details by ID")
    public Mono<ApiResponse<Project>> getProject(
            @PathVariable String projectId,
            Authentication authentication) {
        return projectService.getProjectById(
                        projectId,
                        authentication.getName(),
                        tenantId(authentication))
                .map(ApiResponse::success);
    }

    @GetMapping("/projects/{projectId}/llm-options/{optionId}/credential")
    @Operation(summary = "Get an owned project's saved AI provider key")
    public Mono<ApiResponse<LlmCredentialResponse>> getLlmCredential(
            @PathVariable String projectId,
            @PathVariable String optionId,
            Authentication authentication) {
        return projectService
                .getLlmApiKey(
                        projectId,
                        optionId,
                        authentication.getName(),
                        tenantId(authentication))
                .map(apiKey -> ApiResponse.success(
                        new LlmCredentialResponse(apiKey)));
    }

    @PostMapping("/projects/{projectId}/index")
    @Operation(summary = "Retry indexing owned project files")
    public Mono<ApiResponse<Project>> indexProject(
            @PathVariable String projectId,
            Authentication authentication) {
        String recruiterId = authentication.getName();
        return projectService.getProjectById(
                        projectId,
                        recruiterId,
                        tenantId(authentication))
                .then(codeIndexingService.indexProject(
                        projectId,
                        tenantId(authentication)))
                .then(projectService.getProjectById(
                        projectId,
                        recruiterId,
                        tenantId(authentication)))
                .map(project -> ApiResponse.success(
                        "Project indexing started",
                        project));
    }

    @PutMapping("/projects/{projectId}")
    @Operation(summary = "Save project data without preparing its runtime")
    public Mono<ApiResponse<Project>> updateProject(
            @PathVariable String projectId,
            @Valid @RequestBody CreateRecruiterProjectRequest request,
            Authentication authentication) {
        String recruiterId = authentication.getName();
        return projectService.updateProject(
                        projectId,
                        request,
                        recruiterId,
                        tenantId(authentication))
                .map(ApiResponse::success);
    }

    @PutMapping("/projects/{projectId}/finalize")
    @Operation(summary = "Final-save project data and prepare its runtime")
    public Mono<ApiResponse<Project>> finalizeProject(
            @PathVariable String projectId,
            @Valid @RequestBody CreateRecruiterProjectRequest request,
            Authentication authentication) {
        String recruiterId = authentication.getName();
        return projectService.updateProject(
                        projectId,
                        request,
                        recruiterId,
                        tenantId(authentication))
                .flatMap(project -> {
                    Mono<Void> prepareImage = hasArchive(project)
                            ? projectImageService.rebuildProjectImage(
                                    projectId,
                                    recruiterId,
                                    tenantId(authentication)).then()
                            : Mono.empty();
                    return prepareImage
                            .then(projectService.getProjectById(
                                    projectId,
                                    recruiterId,
                                    tenantId(authentication)));
                })
                .map(project -> ApiResponse.success(
                        "Project saved and runtime prepared",
                        project));
    }

    @PostMapping(value = "/projects/{projectId}/upload", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload project files as ZIP")
    public Mono<ApiResponse<Map<String, String>>> uploadProjectFiles(
            @PathVariable String projectId,
            @RequestPart("file") org.springframework.http.codec.multipart.FilePart file,
            Authentication authentication) {
        String recruiterId = authentication.getName();
        return projectService.getProjectById(
                        projectId,
                        recruiterId,
                        tenantId(authentication))
                .flatMap(project -> r2StorageService.saveProjectZip(projectId, file)
                        .flatMap(key ->
                                projectService.getProjectById(
                                        projectId,
                                        recruiterId,
                                        tenantId(authentication))
                                .flatMap(existing -> {
                                    existing.setProjectArchiveKey(key);
                                    existing.setIndexingStatus("NONE");
                                    existing.setIndexedChunkCount(0);
                                    existing.setImageStatus("NONE");
                                    return projectService.saveProject(existing);
                                })
                                .then(codeIndexingService.indexProject(
                                        projectId,
                                        tenantId(authentication)))
                                .thenReturn(ApiResponse.success(
                                        "Files uploaded and indexing started",
                                        Map.of("key", key)))
                ));
    }

    @PostMapping(
            value = "/projects/{projectId}/skills/upload",
            consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload an AI skills ZIP for a project")
    public Mono<ApiResponse<Map<String, String>>> uploadSkillZip(
            @PathVariable String projectId,
            @RequestPart("file") org.springframework.http.codec.multipart.FilePart file,
            Authentication authentication) {
        String filename = file.filename().toLowerCase(java.util.Locale.ROOT);
        if (!filename.endsWith(".zip")) {
            return Mono.error(com.mutex.common.exception.ApiException.badRequest(
                    "Skills configuration must be a ZIP file."));
        }
        return projectService.getProjectById(
                        projectId,
                        authentication.getName(),
                        tenantId(authentication))
                .then(r2StorageService.saveSkillZip(
                        projectId + "-" + java.util.UUID.randomUUID(),
                        file))
                .map(key -> ApiResponse.success(
                        "Skills uploaded",
                        Map.of("key", key)));
    }

    @PutMapping("/projects/{projectId}/files")
    @Operation(summary = "Update a project-template file without rebuilding the runtime")
    public Mono<ApiResponse<Void>> updateProjectFile(
            @PathVariable String projectId,
            @RequestParam String path,
            @Valid @RequestBody com.mutex.project.dto.FileContentRequest request,
            Authentication authentication) {
        String key = "projects/" + projectId + ".zip";
        String safePath = requireSafeProjectPath(path);
        String recruiterId = authentication.getName();
        return projectService.getProjectById(
                        projectId,
                        recruiterId,
                        tenantId(authentication))
                .flatMap(project -> r2StorageService
                        .updateFileInZip(key, safePath, request.content())
                        .then(Mono.defer(() -> {
                            project.setImageStatus("NONE");
                            return projectService.saveProject(project);
                        }))
                        .then(codeIndexingService.indexProject(
                                projectId,
                                tenantId(authentication))))
                .thenReturn(ApiResponse.success(
                        "File updated and the project index rebuild started",
                        null));
    }

    @DeleteMapping("/projects/{projectId}/files")
    @Operation(summary = "Delete a project-template file without rebuilding the runtime")
    public Mono<ApiResponse<Void>> deleteProjectFile(
            @PathVariable String projectId,
            @RequestParam String path,
            Authentication authentication) {
        String key = "projects/" + projectId + ".zip";
        String safePath = requireSafeProjectPath(path);
        String recruiterId = authentication.getName();
        return projectService.getProjectById(
                        projectId,
                        recruiterId,
                        tenantId(authentication))
                .flatMap(project -> r2StorageService
                        .deleteFileFromZip(key, safePath)
                        .then(Mono.defer(() -> {
                            project.setImageStatus("NONE");
                            return projectService.saveProject(project);
                        }))
                        .then(codeIndexingService.indexProject(
                                projectId,
                                tenantId(authentication))))
                .thenReturn(ApiResponse.success(
                        "File deleted and the project index rebuild started",
                        null));
    }

    @GetMapping("/projects/{projectId}/files-tree")
    @Operation(summary = "Get project files tree")
    public Mono<ApiResponse<PageResponse<String>>> getProjectFilesTree(
            @PathVariable String projectId,
            Authentication authentication,
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "100") Integer size) {
        PageSpec spec = PageSpec.of(
                page,
                size,
                "",
                "path",
                "asc",
                Map.of("path", "path"),
                "path",
                Sort.Direction.ASC);
        return projectService.getProjectById(
                        projectId,
                        authentication.getName(),
                        tenantId(authentication))
                .flatMap(project -> {
                    if (!hasArchive(project)) {
                        return Mono.just(ApiResponse.success(
                                "No starter files have been uploaded",
                                PageResponse.<String>of(
                                        List.of(),
                                        spec.page(),
                                        spec.size(),
                                        0)));
                    }
                    return r2StorageService
                            .getZipFileTree(
                                    project.getProjectArchiveKey(),
                                    spec)
                            .map(files -> ApiResponse.success(
                                    "File tree retrieved",
                                    files));
                });
    }

    @GetMapping("/projects/{projectId}/file-content")
    @Operation(summary = "Get project file content")
    public Mono<ApiResponse<String>> getProjectFileContent(
            @PathVariable String projectId,
            @RequestParam String path,
            Authentication authentication) {
        String safePath = requireSafeProjectPath(path);
        return projectService.getProjectById(
                        projectId,
                        authentication.getName(),
                        tenantId(authentication))
                .flatMap(project -> {
                    if (!hasArchive(project)) {
                        return Mono.just(ApiResponse.success(
                                "No starter files have been uploaded",
                                ""));
                    }
                    return r2StorageService
                            .getZipFileContent(
                                    project.getProjectArchiveKey(),
                                    safePath)
                            .map(content -> ApiResponse.success(
                                    "File content",
                                    content))
                            .defaultIfEmpty(ApiResponse.success(
                                    "Not found or binary file",
                                    ""));
                });
    }

    @PutMapping("/projects/{projectId}/testcases/{tcId}")
    @Operation(summary = "Create or update testcase")
    public Mono<ApiResponse<Project>> upsertTestCase(
            @PathVariable String projectId, @PathVariable String tcId,
            @RequestBody Map<String, Object> testCase,
            Authentication authentication) {
        return projectService.getProjectById(
                        projectId,
                        authentication.getName(),
                        tenantId(authentication))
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
        return projectService.getProjectById(
                        projectId,
                        authentication.getName(),
                        tenantId(authentication))
                .flatMap(t -> {
                    if (t.getTestCases() != null) t.getTestCases().remove(tcId);
                    return projectService.saveProject(t);
                })
                .map(saved -> ApiResponse.success("Test case deleted", saved));
    }

    @PostMapping("/projects/{projectId}/share")
    @Operation(summary = "Invite candidates to a project")
    public Mono<ApiResponse<List<ProjectAccessResponse>>> shareProject(
            @PathVariable String projectId,
            @Valid @RequestBody ShareProjectRequest request,
            Authentication authentication) {
        return projectService.shareProject(
                        projectId,
                        request,
                        authentication.getName(),
                        tenantId(authentication))
                .concatMap(access -> toProjectAccessResponse(projectId, access))
                .collectList()
                .map(access -> ApiResponse.success(
                        "Candidate invitation processed successfully",
                        access));
    }

    @GetMapping("/projects/{projectId}/access")
    @Operation(summary = "Get access list for a project")
    public Mono<ApiResponse<PageResponse<ProjectAccessResponse>>> getProjectAccess(
            @PathVariable String projectId,
            Authentication authentication,
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "20") Integer size,
            @RequestParam(defaultValue = "") String search,
            @RequestParam(defaultValue = "grantedAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDirection) {
        PageSpec spec = PageSpec.of(
                page,
                size,
                search,
                sortBy,
                sortDirection,
                Map.of(
                        "email", "candidateEmail",
                        "grantedAt", "grantedAt",
                        "invitedAt", "invitationSentAt",
                        "joinedAt", "startedAt",
                        "lastAccessedAt", "lastAccessedAt"),
                "grantedAt",
                Sort.Direction.DESC);
        Query query = new Query(new Criteria().andOperator(
                Criteria.where("active").is(1),
                Criteria.where("tenantId")
                        .is(TenantRequestScope.requireTenantId(
                                authentication)),
                Criteria.where("projectId").is(projectId)));
        if (!spec.search().isBlank()) {
            query.addCriteria(Criteria.where("candidateEmail")
                    .regex(spec.searchPattern()));
        }
        return projectService
                .getProjectById(
                        projectId,
                        authentication.getName(),
                        tenantId(authentication))
                .then(reactivePageService.find(
                        query,
                        spec,
                        com.mutex.recruiter.model.ProjectAccess.class))
                .flatMap(result -> Flux.fromIterable(result.items())
                        .concatMap(access -> toProjectAccessResponse(
                                projectId,
                                access))
                        .collectList()
                        .map(result::withItems))
                .map(ApiResponse::success);
    }

    @GetMapping("/projects/{projectId}/access/{email}")
    @Operation(summary = "Get one candidate access status")
    public Mono<ApiResponse<ProjectAccessResponse>> getCandidateAccess(
            @PathVariable String projectId,
            @PathVariable String email,
            Authentication authentication) {
        return projectService.getProjectUser(
                        projectId,
                        email,
                        authentication.getName(),
                        tenantId(authentication))
                .flatMap(access -> toProjectAccessResponse(projectId, access))
                .map(ApiResponse::success);
    }

    private Mono<ProjectAccessResponse> toProjectAccessResponse(
            String projectId,
            com.mutex.recruiter.model.ProjectAccess access) {
        boolean screenLive = screenStreamWebSocketHandler.hasActiveSender(
                projectId,
                access.getCandidateEmail());
        if (access.getStartedAt() == null) {
            return Mono.just(ProjectAccessResponse.from(
                    access,
                    null,
                    null,
                    false));
        }

        return projectSessionRepository
                .findAllByTenantIdAndProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
                        access.getTenantId(),
                        projectId,
                        access.getCandidateEmail(),
                        access.getStartedAt(),
                        1)
                .take(100)
                .collectList()
                .map(sessions -> {
                    ProjectSession latestSubmission = sessions.stream()
                            .filter(session ->
                                    session.getLastSubmissionAt() != null)
                            .max(java.util.Comparator.comparing(
                                    ProjectSession::getLastSubmissionAt))
                            .orElse(null);
                    return ProjectAccessResponse.from(
                            access,
                            sessions.stream()
                                    .map(ProjectSession::getSubmittedAt)
                                    .filter(Objects::nonNull)
                                    .max(LocalDateTime::compareTo)
                                    .orElse(null),
                            resolveSessionStatus(sessions),
                            screenLive,
                            latestSubmission);
                });
    }

    private String resolveSessionStatus(List<ProjectSession> sessions) {
        if (sessions.stream().anyMatch(this::isSessionLive)) {
            return "ACTIVE";
        }
        return sessions.isEmpty()
                ? null
                : resolveSessionStatus(sessions.getFirst());
    }

    private String resolveSessionStatus(ProjectSession session) {
        if ("ACTIVE".equals(session.getStatus())) {
            return isSessionLive(session) ? "ACTIVE" : "EXPIRED";
        }
        return session.getStatus();
    }

    private boolean isSessionLive(ProjectSession session) {
        return "ACTIVE".equals(session.getStatus())
                && session.getExpiresAt() != null
                && session.getExpiresAt().isAfter(LocalDateTime.now());
    }

    @PutMapping("/projects/{projectId}/access/{email}/revoke")
    @Operation(summary = "Revoke access for a candidate")
    public Mono<ApiResponse<Void>> revokeAccess(
            @PathVariable String projectId,
            @PathVariable String email,
            Authentication authentication) {
        return projectService.revokeAccess(
                        projectId,
                        email,
                        authentication.getName(),
                        tenantId(authentication))
                .thenReturn(ApiResponse.successMessage("Access revoked successfully"));
    }

    @GetMapping("/projects/{projectId}/recordings/{email}")
    @Operation(summary = "Get screen recording info for a candidate")
    public Mono<ApiResponse<ScreenRecording>> getRecordingInfo(
            @PathVariable String projectId,
            @PathVariable String email,
            Authentication authentication) {
        return screenRecordingService.getLatestCompletedRecording(
                        projectId,
                        email,
                        authentication.getName(),
                        tenantId(authentication))
                .map(ApiResponse::success);
    }

    @PostMapping("/recordings/complete")
    @PreAuthorize("hasRole('CANDIDATE')")
    @Operation(summary = "Finalize the candidate session's single recording")
    public Mono<ApiResponse<ScreenRecording>> completeRecording(
            @RequestParam String projectId,
            @RequestParam String projectSessionId,
            @RequestParam String candidateEmail,
            Authentication authentication) {
        CandidateRequestScope scope = requireCandidateRecordingIdentity(
                authentication,
                candidateEmail);
        scope.requireProject(projectId);
        return projectSessionService.getCandidateRecordingSession(
                        projectSessionId,
                        scope.email(),
                        scope.projectId(),
                        scope.projectAccessId(),
                        scope.tenantId())
                .then(screenRecordingService
                .authorizeCandidateRecording(
                        projectSessionId,
                        projectId,
                        scope.email(),
                        scope.tenantId()))
                .then(screenRecordingService.completeRecording(
                        projectSessionId,
                        scope.email(),
                        scope.tenantId()))
                .map(ApiResponse::success);
    }

    @PostMapping(value = "/recordings/upload", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('CANDIDATE')")
    @Operation(summary = "Append an ordered segment to the candidate session recording")
    public Mono<ApiResponse<Map<String, Object>>> uploadRecordingSegment(
            @RequestParam String projectId,
            @RequestParam String projectSessionId,
            @RequestParam String candidateEmail,
            @RequestParam int partIndex,
            @RequestPart("file") org.springframework.http.codec.multipart.FilePart file,
            Authentication authentication) {
        CandidateRequestScope scope = requireCandidateRecordingIdentity(
                authentication,
                candidateEmail);
        scope.requireProject(projectId);
        if (partIndex < 0
                || partIndex > MAX_RECORDING_PART_INDEX) {
            throw com.mutex.common.exception.ApiException.badRequest(
                    "Recording part index is outside the supported range");
        }
        return projectSessionService.getCandidateRecordingSession(
                        projectSessionId,
                        scope.email(),
                        scope.projectId(),
                        scope.projectAccessId(),
                        scope.tenantId())
                .then(screenRecordingService
                .prepareRecording(
                        projectSessionId,
                        projectId,
                        scope.email(),
                        scope.tenantId()))
                .flatMap(recording -> r2StorageService
                        .appendRecordingSegment(
                                recording.getStorageKey(),
                                partIndex,
                                file)
                        .flatMap(persistedSize ->
                                screenRecordingService.recordPersistedSize(
                                        recording.getId(),
                                        partIndex,
                                        persistedSize,
                                        scope.tenantId())))
                .map(recording -> ApiResponse.success(
                        "Recording segment accepted",
                        Map.of(
                                "recordingId", recording.getId(),
                                "status", recording.getStatus())));
    }

    @GetMapping("/projects/{projectId}/video-recordings/candidates/{candidateEmail}")
    @Operation(summary = "Get persisted recordings for a specific candidate")
    public Mono<ApiResponse<PageResponse<ScreenRecording>>> getCandidateRecordings(
            @PathVariable String projectId,
            @PathVariable String candidateEmail,
            Authentication authentication,
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "20") Integer size,
            @RequestParam(defaultValue = "startedAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDirection) {
        PageSpec spec = PageSpec.of(
                page,
                size,
                "",
                sortBy,
                sortDirection,
                Map.of(
                        "startedAt", "startedAt",
                        "completedAt", "completedAt",
                        "durationSeconds", "durationSeconds",
                        "totalSizeBytes", "totalSizeBytes"),
                "startedAt",
                Sort.Direction.DESC);
        return screenRecordingService.getRecordingsForCandidate(
                        projectId,
                        candidateEmail,
                        authentication.getName(),
                        spec,
                        tenantId(authentication))
                .map(ApiResponse::success);
    }

    @GetMapping("/recordings/{recordingId}/content")
    @Operation(summary = "Stream the complete candidate recording")
    public Mono<org.springframework.http.ResponseEntity<org.springframework.core.io.Resource>> viewRecording(
            @PathVariable String recordingId,
            @RequestHeader(
                    value = org.springframework.http.HttpHeaders.RANGE,
                    required = false)
            String range,
            Authentication authentication) {
        if (range != null
                && !range.matches("bytes=\\d*-\\d*")) {
            return Mono.error(com.mutex.common.exception.ApiException
                    .badRequest("Invalid recording byte range"));
        }
        return screenRecordingService
                .requireRecruiterRecording(
                        recordingId,
                        authentication.getName(),
                        tenantId(authentication))
                .flatMap(recording -> r2StorageService
                        .openObject(recording.getStorageKey(), range)
                        .map(storedObject -> {
                            org.springframework.core.io.Resource resource =
                                    new org.springframework.core.io.InputStreamResource(
                                            storedObject.stream());
                            org.springframework.http.ResponseEntity.BodyBuilder response =
                                    org.springframework.http.ResponseEntity.status(
                                            storedObject.contentRange() == null
                                                    ? org.springframework.http.HttpStatus.OK
                                                    : org.springframework.http.HttpStatus.PARTIAL_CONTENT);
                            response.header(
                                    org.springframework.http.HttpHeaders.ACCEPT_RANGES,
                                    "bytes");
                            if (storedObject.contentRange() != null) {
                                response.header(
                                        org.springframework.http.HttpHeaders.CONTENT_RANGE,
                                        storedObject.contentRange());
                            }
                            if (storedObject.eTag() != null) {
                                response.eTag(storedObject.eTag());
                            }
                            return response
                                    .contentLength(storedObject.contentLength())
                                    .contentType(org.springframework.http.MediaType
                                            .parseMediaType(recording.getContentType()))
                                    .body(resource);
                        }));
    }

    @DeleteMapping("/projects/{projectId}")
    @Operation(summary = "Delete a project and all associated data (candidates, recordings, access links)")
    public Mono<ApiResponse<Void>> deleteProject(
            @PathVariable String projectId,
            Authentication authentication) {
        return projectService.deleteProject(
                        projectId,
                        authentication.getName(),
                        tenantId(authentication))
                .thenReturn(ApiResponse.successMessage("Project and all associated data deleted"));
    }

    private boolean hasArchive(Project project) {
        return project.getProjectArchiveKey() != null && !project.getProjectArchiveKey().isBlank();
    }

    private static String tenantId(Authentication authentication) {
        return TenantRequestScope.requireTenantId(authentication);
    }

    private String requireSafeProjectPath(String path) {
        if (path == null
                || path.isBlank()
                || path.length() > MAX_PROJECT_PATH_LENGTH
                || path.indexOf('\0') >= 0
                || path.contains("\\")) {
            throw com.mutex.common.exception.ApiException.badRequest("Invalid project file path");
        }
        String normalized = path.startsWith("/") ? path.substring(1) : path;
        if (path.startsWith("/") || java.util.Arrays.stream(normalized.split("/"))
                .anyMatch(segment -> segment.isBlank()
                        || ".".equals(segment)
                        || "..".equals(segment))) {
            throw com.mutex.common.exception.ApiException.badRequest("Invalid project file path");
        }
        return normalized;
    }

    private static CandidateRequestScope requireCandidateRecordingIdentity(
            Authentication authentication,
            String requestedEmail) {
        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        String authenticatedEmail = scope.email()
                .trim()
                .toLowerCase(java.util.Locale.ROOT);
        String normalizedRequestedEmail = requestedEmail
                .trim()
                .toLowerCase(java.util.Locale.ROOT);
        if (!authenticatedEmail.equals(normalizedRequestedEmail)) {
            throw com.mutex.common.exception.ApiException.forbidden(
                    "Candidate recording identity does not match");
        }
        return scope;
    }

    private static void addExactFilter(
            Query query,
            String field,
            String value) {
        if (value != null && !value.isBlank()) {
            String normalized = "category".equals(field)
                    ? value.trim().toLowerCase(java.util.Locale.ROOT)
                    : value.trim().toUpperCase(java.util.Locale.ROOT);
            query.addCriteria(Criteria.where(field)
                    .is(normalized));
        }
    }

}
