# Java-Level Module Deep Dive: `project`

This document provides the exact line-by-line, code-block style explanation of the **Project** module. This is the largest core module, responsible for AI project generation, session management, and candidate sandbox orchestration.

---

## 1. `ProjectController.java`

Handles HTTP requests for retrieving public templates and managing active candidate/practice coding sessions.

```java
@RestController
@RequiredArgsConstructor
@Slf4j
@SecurityRequirement(name = "Bearer Authentication")
public class ProjectController {
    private final ProjectService projectService;
    private final ProjectSessionService projectSessionService;
    private final LocalStorageService localStorageService;
    private final com.mutex.execution.service.TestCaseExecutionService testCaseExecutionService;
```
*   Injected dependencies. Note the cross-module dependency on `TestCaseExecutionService`.

```java
    @GetMapping("/api/templates")
    public Flux<Project> getTemplates() {
        return projectService.getProjects(true, null);
    }
```
*   `getTemplates()`: Fetches all public project templates. Passes `isPublic=true` to the service.

```java
    @PostMapping("/api/practice/projects")
    @ResponseStatus(HttpStatus.CREATED)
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
```
*   `createProject()`: Initializes a **Project Session** (a temporary instance of a template for a specific user to code in). Extracts their role from the JWT to determine if they are a Candidate or Practice user.

```java
    @PutMapping("/api/practice/projects/{id}/files/content")
    public Mono<ApiResponse<ProjectResponse>> updateFile(...) {
        return projectSessionService.updateFileContent(id, path, request, authentication.getName())
                .map(p -> ApiResponse.success("File updated", p));
    }
```
*   `updateFile()`: Receives code modifications from the frontend IDE and proxies them to the Docker container.

```java
    @GetMapping("/api/practice/projects/{id}/download")
    public Mono<ResponseEntity<InputStreamResource>> downloadProjectZip(...) {
        return projectSessionService.getProjectSessionById(id, authentication.getName())
                .map(p -> {
                    if (p.projectS3Key() == null) throw ApiException.notFound("No S3 key");
                    try {
                        InputStreamResource resource = new InputStreamResource(localStorageService.getFileStream(p.projectS3Key()));
                        return ResponseEntity.ok()
                                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + id + ".zip\"")
                                .contentType(MediaType.parseMediaType("application/zip"))
                                .body(resource);
                    } catch (Exception e) { throw ApiException.internalError("Failed to read"); }
                });
    }
```
*   `downloadProjectZip()`: Allows a user to download their entire coding environment as a ZIP archive. Uses Spring's `InputStreamResource` to stream the file directly from disk/S3 over HTTP without loading it entirely into RAM.

```java
    @PostMapping("/api/practice/projects/{id}/submit")
    public Mono<ApiResponse<ExecutionResult>> submitProject(...) {
        return projectSessionService.submitProjectSession(id, authentication.getName())
                .then(testCaseExecutionService.executeTests(id, authentication.getName()))
                .map(result -> ApiResponse.success("Project submitted", result));
    }
```
*   `submitProject()`: Triggers the final submission. It first locks the session (`submitProjectSession`) and then `.then(...)` triggers the `TestCaseExecutionService` to evaluate the code inside the Docker container against the hidden test cases.

---

## 2. `ProjectService.java`

The core database logic for the master `Project` collection (templates).

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class ProjectService {
    // ... repository injections ...
    private final com.mutex.terminal.service.DockerTerminalService dockerTerminalService;
```

```java
    public Mono<Project> createProject(CreateRecruiterProjectRequest request, boolean isPublic, String ownerId) {
        Project project = Project.builder()
                .isPublic(isPublic)
                .ownerId(ownerId)
                .name(request.name())
                .description(request.description())
                .readme(request.readme())
                .difficulty(request.difficulty() != null ? request.difficulty() : "MEDIUM")
                .tags(request.tags() != null ? request.tags() : new ArrayList<>())
                .languages(request.languages() != null ? request.languages() : new ArrayList<>())
                .category(request.category() != null ? request.category() : "fullstack")
                .projectS3Key(request.projectS3Key())
                .estimatedMinutes(request.estimatedMinutes())
                .dockerFilePath(request.dockerFilePath() != null ? request.dockerFilePath() : "Dockerfile")
                .testCases(request.testCases())
                .status("ACTIVE")
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
        return projectRepository.save(project)
                .doOnNext(savedProject -> {
                    if (savedProject.getProjectS3Key() != null && !savedProject.getProjectS3Key().isEmpty()) {
                        dockerTerminalService.buildDockerImage(
                                "mutex-template-" + savedProject.getId().toLowerCase(), 
                                savedProject.getProjectS3Key(), 
                                savedProject.getDockerFilePath()
                        ).subscribe(
                                null,
                                e -> log.error("Failed to build docker image for project " + savedProject.getId(), e)
                        );
                    }
                });
    }
```
*   `createProject()`: Service method that constructs and saves a new coding project template.
*   `Project.builder()`: Begins fluent instantiation of a `Project` document.
*   `.isPublic(isPublic)`: Sets visibility flag (true for public templates, false for private recruiter-owned challenges).
*   `.ownerId(ownerId)`: Stores creator ID.
*   `.name(request.name())`: Maps name of the project.
*   `.description(request.description())`: Maps descriptive text.
*   `.readme(request.readme())`: Maps markdown instructions.
*   `.difficulty(...)`: Maps difficulty level, defaulting to `"MEDIUM"` if null.
*   `.tags(...)`: Maps lists of metadata tags, defaulting to a new empty array list if null.
*   `.languages(...)`: Maps languages supported. Default initialized to a new empty `ArrayList<>` to prevent null references while avoiding hardcoding defaults.
*   `.category(...)`: Maps category type, defaulting to `"fullstack"` if null.
*   `.projectS3Key(request.projectS3Key())`: Sets path key of source archive in storage.
*   `.estimatedMinutes(request.estimatedMinutes())`: Sets maximum duration allowed for interview.
*   `.dockerFilePath(...)`: Sets instruction path for building docker sandbox, defaulting to `"Dockerfile"`.
*   `.testCases(request.testCases())`: Maps hidden test cases.
*   `.status("ACTIVE")`: Marks project template status as active on startup.
*   `.createdAt(LocalDateTime.now())` / `.updatedAt(LocalDateTime.now())`: Configures timestamps.
*   `.build()`: Outputs the built `Project` object.
*   `projectRepository.save(project)`: Asynchronously persists new template in MongoDB.
*   `doOnNext(...)`: Post-save side-effect executed on reactive publisher pipeline.
*   `if (savedProject.getProjectS3Key() != null ...)`: Checks if template contains a code zip file.
*   `dockerTerminalService.buildDockerImage(...)`: Triggers asynchronous building of isolated Docker image.
*   `.subscribe(null, e -> ...)`: Non-blocking fire-and-forget subscription that runs build task on background threads and logs any failures.

```java
    public Mono<Project> getProjectById(String projectId, boolean isPublic, String ownerId) {
        return projectRepository.findById(projectId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")))
                .flatMap(project -> {
                    if (!isPublic) {
                        if (project.getOwnerId() == null || !project.getOwnerId().equals(ownerId)) {
                            return Mono.error(ApiException.forbidden("Access denied to this project"));
                        }
                    }
                    return Mono.just(project);
                });
    }
```
*   `getProjectById()`: Retrieves project template by ID with strict access control.
*   `projectRepository.findById(projectId)`: Queries project by ID.
*   `switchIfEmpty(...)`: Emits 404 ApiException if project template does not exist.
*   `flatMap(project -> ...)`: Validates ownership if the project is private (`!isPublic`).
*   `if (project.getOwnerId() == null || !project.getOwnerId().equals(ownerId))`: Checks if the current requester is the actual creator of the private project.
*   `Mono.error(ApiException.forbidden(...))`: Rejects access with HTTP 403 Forbidden.
*   `Mono.just(project)`: Wraps and returns the validated project model.

```java
    public Mono<Void> deleteProject(String projectId, boolean isPublic, String ownerId) {
        return getProjectById(projectId, isPublic, ownerId)
                .flatMap(project -> {
                    project.setActive(0);
                    if (isPublic) {
                        return projectRepository.save(project).then();
                    } else {
                        return projectRepository.save(project)
                                .then(projectAccessRepository.findByRecruiterProjectId(projectId)
                                        .doOnNext(a -> a.setActive(0))
                                        .flatMap(projectAccessRepository::save)
                                        .then())
                                .then(screenRecordingRepository.findByRecruiterProjectId(projectId)
                                        .doOnNext(s -> s.setActive(0))
                                        .flatMap(screenRecordingRepository::save)
                                        .then())
                                .then(userLLMSettingsRepository.findByRecruiterProjectId(projectId)
                                        .doOnNext(u -> u.setActive(0))
                                        .flatMap(userLLMSettingsRepository::save)
                                        .then());
                    }
                });
    }
```
*   `deleteProject()`: Deactivates project template and performs cascade soft-deletes of related records.
*   `getProjectById(projectId, isPublic, ownerId)`: Fetches project template while verifying authorization.
*   `flatMap(project -> ...)`: Sets project state to inactive.
*   `project.setActive(0)`: Soft deactivates project template in DB.
*   `if (isPublic)`: Public templates do not have candidate settings or recordings associated.
*   `projectRepository.save(project).then()`: Saves project template and returns empty completion `Mono<Void>`.
*   `projectRepository.save(project)`: Saves the deactivated project template.
*   `.then(...)`: Sequentially triggers cascade soft-deletes of other dependent collections.
*   `projectAccessRepository.findByRecruiterProjectId(projectId)`: Fetches all candidate access records for this project.
*   `.doOnNext(a -> a.setActive(0))`: Flags access record as inactive.
*   `flatMap(projectAccessRepository::save)`: Saves the updated inactive access records.
*   `screenRecordingRepository.findByRecruiterProjectId(projectId)`: Fetches candidate screen recordings.
*   `.doOnNext(s -> s.setActive(0))`: Flags screen recordings as inactive.
*   `flatMap(screenRecordingRepository::save)`: Saves deactivated recording records.
*   `userLLMSettingsRepository.findByRecruiterProjectId(projectId)`: Fetches candidate LLM configuration records.
*   `.doOnNext(u -> u.setActive(0))`: Flags LLM settings records as inactive.
*   `flatMap(userLLMSettingsRepository::save)`: Saves deactivated settings records.
*   `.then()`: Discards intermediates and wraps results to a clean `Mono<Void>` completion.

```java
    public Mono<Void> shareProject(String projectId, ShareProjectRequest request, String recruiterId) {
        return getProjectById(projectId, false, recruiterId)
                .flatMap(project -> {
                    if (!"COMPLETED".equals(project.getIndexingStatus())) { 
                        throw com.mutex.common.exception.ApiException.badRequest("Cannot share or publish project while indexing is incomplete."); 
                    }
                    project.setStatus("ACTIVE");
                    return projectRepository.save(project)
                            .thenMany(Flux.fromIterable(request.emails())
                                    .flatMap(email ->
                                            projectAccessRepository.findByRecruiterProjectIdAndUserEmail(projectId, email)
                                                    .switchIfEmpty(Mono.defer(() -> {
                                                        ProjectAccess access = ProjectAccess.builder()
                                                                .recruiterProjectId(projectId)
                                                                .userEmail(email)
                                                                .otpVerified(false)
                                                                .active(1)
                                                                .grantedAt(LocalDateTime.now())
                                                                .build();
                                                        return projectAccessRepository.save(access);
                                                    }))
                                                    .flatMap(access -> {
                                                        access.setActive(1);
                                                        access.setStartedAt(null);
                                                        access.setOtpVerified(false);
                                                        return projectAccessRepository.save(access);
                                                    })
                                                    .then(otpService.sendProjectInvitation(email, projectId, project.getName()))
                                    )
                            )
                            .then();
                });
    }
```
*   `shareProject()`: Grants candidates access permissions to private projects and sends out email invitations.
*   `getProjectById(projectId, false, recruiterId)`: Fetches target project validating recruiter owns it.
*   `if (!"COMPLETED".equals(project.getIndexingStatus()))`: **New Check.** Blocks sharing/publishing a project unless the codebase indexing is fully completed (so that AI chat capabilities are ready).
*   `project.setStatus("ACTIVE")`: Ensures template is in `"ACTIVE"` status.
*   `projectRepository.save(project)`: Updates status in database.
*   `thenMany(...)`: Chits down to multi-item publisher to process multiple candidate invites.
*   `Flux.fromIterable(request.emails())`: Emits candidate email addresses list.
*   `flatMap(email -> ...)`: Concurrently runs invite pipeline for each candidate email.
*   `findByRecruiterProjectIdAndUserEmail(projectId, email)`: Searches for existing candidate project access details.
*   `switchIfEmpty(...)`: If candidate has never been invited, builds a brand new access model.
*   `ProjectAccess.builder()`: Fluent builder for `ProjectAccess`.
*   `.recruiterProjectId(projectId)`: Links access grant to the project ID.
*   `.userEmail(email)`: Sets candidate's email.
*   `.otpVerified(false)` / `.active(1)` / `.grantedAt(LocalDateTime.now())`: Configures base access values.
*   `projectAccessRepository.save(access)`: Saves the new access record.
*   `flatMap(access -> ...)`: Re-activates access and resets state details if record was already existing.
*   `access.setActive(1)`: Ensures access status is active.
*   `access.setStartedAt(null)`: Resets start time (resets interview timer for candidate).
*   `access.setOtpVerified(false)`: Resets OTP verification state.
*   `projectAccessRepository.save(access)`: Persists active/reset access details.
*   `then(...)`: Chains invitation dispatch next.
*   `otpService.sendProjectInvitation(...)`: Sends SMTP notification containing candidate interview invitation link.
*   `.then()`: Resolves and completes as empty `Mono<Void>`.

```java
    public Mono<Project> saveProject(Project project) {
        return projectRepository.save(project);
    }
```
*   `saveProject()`: Persists a `Project` entity directly.
*   `projectRepository.save(project)`: Calls the reactive repository to save/update the document in MongoDB, returning a `Mono<Project>`.

```java
    public Flux<Project> getProjects(boolean isPublic, String ownerId) {
        if (isPublic) {
            return projectRepository.findByIsPublicTrueAndStatus("ACTIVE")
                    .sort((a, b) -> Integer.compare(a.getOrder(), b.getOrder()));
        } else {
            return projectRepository.findByOwnerId(ownerId);
        }
    }
```
*   `getProjects()`: Retrieves multiple projects based on public status.
*   `if (isPublic)`: Evaluates if public templates are requested.
*   `projectRepository.findByIsPublicTrueAndStatus("ACTIVE")`: Queries active public projects.
*   `.sort(...)`: Sorts projects ascending by their order field.
*   `else`: Fallback block for private projects.
*   `projectRepository.findByOwnerId(ownerId)`: Returns all projects owned by the specified recruiter ID.

```java
    public Flux<Project> getAdminTemplates() {
        return projectRepository.findByIsPublicTrueAndStatus("ACTIVE")
                .sort((a, b) -> Integer.compare(a.getOrder(), b.getOrder()));
    }
```
*   `getAdminTemplates()`: Helper to retrieve active templates for the admin dashboard.
*   `findByIsPublicTrueAndStatus("ACTIVE")`: Filters active public templates.
*   `.sort(...)`: Sorts templates ascending by their designated order.

```java
    public Flux<Project> getAdminTemplatesIncludingInactive() {
        return projectRepository.findAll()
                .filter(Project::isPublic)
                .sort((a, b) -> Integer.compare(a.getOrder(), b.getOrder()));
    }
```
*   `getAdminTemplatesIncludingInactive()`: Retrieves all public templates, regardless of active status.
*   `projectRepository.findAll()`: Fetches all projects in the database.
*   `.filter(Project::isPublic)`: Retains only those marked public.
*   `.sort(...)`: Sorts the resulting stream by order.

```java
    public Mono<Project> getPublicProjectById(String projectId) {
        return projectRepository.findById(projectId)
                .filter(Project::isPublic)
                .switchIfEmpty(Mono.error(ApiException.notFound("Public Template not found")));
    }
```
*   `getPublicProjectById()`: Safely retrieves a single public project by ID.
*   `projectRepository.findById(projectId)`: Queries project by ID.
*   `.filter(Project::isPublic)`: Rejects the result if it is not marked public.
*   `switchIfEmpty(...)`: Throws a 404 ApiException if no project was found or it was not public.

```java
    public Mono<Project> updateProject(String projectId, CreateRecruiterProjectRequest request, boolean isPublic, String ownerId) {
        return getProjectById(projectId, isPublic, ownerId)
                .flatMap(project -> {
                    project.setName(request.name());
                    if (request.description() != null) project.setDescription(request.description());
                    if (request.readme() != null) project.setReadme(request.readme());
                    if (request.difficulty() != null) project.setDifficulty(request.difficulty());
                    if (request.tags() != null) project.setTags(request.tags());
                    if (request.languages() != null) project.setLanguages(request.languages());
                    if (request.category() != null) project.setCategory(request.category());
                    if (request.projectS3Key() != null && !request.projectS3Key().isEmpty()) project.setProjectS3Key(request.projectS3Key());
                    if (request.estimatedMinutes() > 0) project.setEstimatedMinutes(request.estimatedMinutes());
                    if (request.dockerFilePath() != null) project.setDockerFilePath(request.dockerFilePath());
                    if (request.testCases() != null) project.setTestCases(request.testCases());
                    project.setUpdatedAt(LocalDateTime.now());
                    return projectRepository.save(project)
                            .doOnNext(savedProject -> {
                                if (savedProject.getProjectS3Key() != null && !savedProject.getProjectS3Key().isEmpty()) {
                                    dockerTerminalService.buildDockerImage(
                                            "mutex-template-" + savedProject.getId().toLowerCase(), 
                                            savedProject.getProjectS3Key(), 
                                            savedProject.getDockerFilePath()
                                    ).subscribe(
                                            null,
                                            e -> log.error("Failed to build docker image for project " + savedProject.getId(), e)
                                    );
                                }
                            });
                });
    }
```
*   `updateProject()`: Updates an existing project template.
*   `getProjectById(...)`: Validates that the recruiter has access to update the project.
*   `.flatMap(project -> ...)`: Modifies the project fields with request values.
*   `project.setName(...)`: Updates the name.
*   `if (request.description() != null)` etc: Conditionally updates description, readme, difficulty, tags, languages, category, S3 key, estimated minutes, docker file path, and test cases.
*   `project.setUpdatedAt(LocalDateTime.now())`: Updates the modification timestamp.
*   `projectRepository.save(project)`: Saves changes in MongoDB.
*   `doOnNext(...)`: Post-save callback triggering async Docker image build if S3 key is present.

```java
    public Mono<Void> revokeAccess(String projectId, String email, String recruiterId) {
        return getProjectById(projectId, false, recruiterId)
                .then(projectAccessRepository.findByRecruiterProjectIdAndUserEmail(projectId, email))
                .switchIfEmpty(Mono.error(ApiException.notFound("Access not found")))
                .flatMap(access -> {
                    access.setActive(0);
                    return projectAccessRepository.save(access);
                })
                .then();
    }
```
*   `revokeAccess()`: Revokes candidate access to a recruiter-owned project.
*   `getProjectById(projectId, false, recruiterId)`: Validates that the recruiter owns this project.
*   `projectAccessRepository.findByRecruiterProjectIdAndUserEmail(...)`: Finds the specific candidate access record.
*   `switchIfEmpty(...)`: Returns a 404 ApiException if no access record exists.
*   `access.setActive(0)`: Marks the access active flag to `0` (soft delete/revoke).
*   `projectAccessRepository.save(access)`: Saves the deactivated access record.
*   `.then()`: Maps to a completed empty `Mono<Void>`.

```java
    public Flux<ProjectAccess> getProjectUsers(String projectId, String recruiterId) {
        return getProjectById(projectId, false, recruiterId)
                .thenMany(projectAccessRepository.findByRecruiterProjectId(projectId));
    }
```
*   `getProjectUsers()`: Returns list of candidate accesses for a recruiter project.
*   `getProjectById(...)`: Verifies recruiter ownership first.
*   `thenMany(...)`: Chains to query all accesses matching the project ID.

```java
    public Mono<UserLLMSettings> getLLMSettings(String projectId, String email, String recruiterId) {
        return getProjectById(projectId, false, recruiterId)
                .then(userLLMSettingsRepository.findByRecruiterProjectIdAndUserEmail(projectId, email))
                .switchIfEmpty(Mono.error(ApiException.notFound("LLM settings not found")));
    }
```
*   `getLLMSettings()`: Fetches custom candidate-level LLM configuration.
*   `getProjectById(...)`: Verifies recruiter ownership.
*   `userLLMSettingsRepository.findByRecruiterProjectIdAndUserEmail(...)`: Queries LLM settings for this candidate.
*   `switchIfEmpty(...)`: Emits 404 ApiException if not configured.

```java
    public Mono<UserLLMSettings> saveLLMSettings(String projectId, String email,
                                                 LLMSettingsRequest request, String recruiterId) {
        return getProjectById(projectId, false, recruiterId)
                .then(userLLMSettingsRepository.findByRecruiterProjectIdAndUserEmail(projectId, email)
                        .switchIfEmpty(Mono.defer(() -> Mono.just(UserLLMSettings.builder()
                                .recruiterProjectId(projectId)
                                .userEmail(email)
                                .createdAt(LocalDateTime.now())
                                .build())))
                )
                .flatMap(settings -> {
                    settings.setProvider(request.provider());
                    settings.setModel(request.model());
                    if (request.apiKey() != null && !request.apiKey().isEmpty()) {
                        settings.setEncryptedApiKey(encryptionUtil.encrypt(request.apiKey()));
                    }
                    if (request.secretKey() != null && !request.secretKey().isEmpty()) {
                        settings.setEncryptedSecretKey(encryptionUtil.encrypt(request.secretKey()));
                    }
                    settings.setEndpoint(request.endpoint());
                    settings.setCapabilities(request.capabilities());
                    settings.setMaxTokens(request.maxTokens());
                    settings.setScreenRecordingEnabled(request.screenRecordingEnabled());
                    settings.setUpdatedAt(LocalDateTime.now());
                    return userLLMSettingsRepository.save(settings);
                });
    }
```
*   `saveLLMSettings()`: Creates or updates custom LLM parameters for a candidate.
*   `getProjectById(...)`: Validates recruiter owns project.
*   `userLLMSettingsRepository.findByRecruiterProjectIdAndUserEmail(...)`: Searches for existing LLM settings.
*   `switchIfEmpty(...)`: If not found, instantiates a new `UserLLMSettings` via builder.
*   `flatMap(settings -> ...)`: Sets model parameters (provider, model, endpoint, capabilities, maxTokens, screenRecordingEnabled).
*   `encryptionUtil.encrypt(...)`: Encrypts sensitive keys (apiKey, secretKey) prior to database persistence.
*   `settings.setUpdatedAt(...)`: Updates timestamp.
*   `userLLMSettingsRepository.save(settings)`: Saves updated settings to database.

```java
    public Mono<ScreenRecording> getRecordingInfo(String projectId, String email, String recruiterId) {
        return getProjectById(projectId, false, recruiterId)
                .then(screenRecordingRepository.findByRecruiterProjectIdAndUserEmailAndStatus(
                        projectId, email, "COMPLETED"))
                .switchIfEmpty(Mono.error(ApiException.notFound("Recording not found")));
    }
```
*   `getRecordingInfo()`: Retrieves meta-information about a completed recording session.
*   `getProjectById(...)`: Verifies recruiter ownership.
*   `screenRecordingRepository.findByRecruiterProjectIdAndUserEmailAndStatus(...)`: Queries completed recordings for this candidate.
*   `switchIfEmpty(...)`: Throws a 404 ApiException if no completed recording is found.

```java
    public Mono<Map<String, Object>> saveRecordingChunk(String projectId, RecordingChunkRequest request, String recruiterId) {
        return getProjectById(projectId, false, recruiterId)
                .then(screenRecordingRepository.findByRecruiterProjectIdAndUserEmailAndStatus(
                        projectId, request.userEmail(), "RECORDING"))
                .switchIfEmpty(Mono.defer(() -> {
                    ScreenRecording recording = ScreenRecording.builder()
                            .recruiterProjectId(projectId)
                            .userEmail(request.userEmail())
                            .s3ChunkKeys(new ArrayList<>())
                            .status("RECORDING")
                            .startedAt(LocalDateTime.now())
                            .build();
                    return screenRecordingRepository.save(recording);
                }))
                .flatMap(recording -> {
                    List<String> keys = recording.getS3ChunkKeys() != null
                            ? new ArrayList<>(recording.getS3ChunkKeys()) : new ArrayList<>();
                    if (!keys.contains(request.chunkKey())) {
                        keys.add(request.chunkKey());
                    }
                    recording.setS3ChunkKeys(keys);
                    recording.setTotalSizeBytes(recording.getTotalSizeBytes() + request.chunkSizeBytes());
                    return screenRecordingRepository.save(recording);
                })
                .map(recording -> Map.of("recordingId", recording.getId(), "status", "saved"));
    }
```
*   `saveRecordingChunk()`: Saves an incoming video chunk for candidate screen recording.
*   `getProjectById(...)`: Verifies recruiter ownership.
*   `findByRecruiterProjectIdAndUserEmailAndStatus(...)`: Checks if there is an active recording session in status `"RECORDING"`.
*   `switchIfEmpty(...)`: If not, builds a new `ScreenRecording` in `"RECORDING"` state with timestamps.
*   `flatMap(recording -> ...)`: Appends the new S3 key chunk reference (`chunkKey`) to the chunk key list.
*   `recording.setTotalSizeBytes(...)`: Increments the total size of the recording.
*   `screenRecordingRepository.save(recording)`: Saves updated recording metadata.
*   `.map(...)`: Returns a success map containing the recording ID and status.

---

## 3. `ProjectSessionService.java`

Handles transient "Sessions" - these are created when a user actually starts coding.

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class ProjectSessionService {
    // ... repositories & docker service ...
```

```java
    public Mono<ProjectResponse> createProjectSession(CreateProjectRequest request, String userId, String userRole) {
        if (request.projectId() != null && !request.projectId().isEmpty()) {
            return projectRepository.findById(request.projectId())
                    .switchIfEmpty(Mono.error(ApiException.notFound("Project Template not found")))
                    .flatMap(template -> {
                        ProjectSession session = ProjectSession.builder()
                                .userId(userId)
                                .projectId(template.getId())
                                .projectS3Key(template.getProjectS3Key()) // Inherit the template's source code
                                .testCases(template.getTestCases())       // Inherit the test cases
                                .dockerFilePath(template.getDockerFilePath())
                                .llmOptions(template.getLlmOptions())     // Inherit LLM options
                                .status("ACTIVE")
                                .build();
                        return projectSessionRepository.save(session);
                    })
                    // ...
```
*   `createProjectSession()`: When a user clicks "Start Project", this duplicates the metadata (like the ZIP S3 Key and Test Cases) from the immutable `Project` template into a mutable `ProjectSession` document owned by `userId`.

```java
    public Mono<ProjectResponse> getProjectSessionById(String id, String userId) {
        return projectSessionRepository.findById(id)
                // ... checks existence and access ...
                .flatMap(session -> {
                    if ("CANDIDATE".equals(session.getUserRole()) && session.getProjectId() != null && "ACTIVE".equals(session.getStatus())) {
                        return projectAccessRepository.findByRecruiterProjectIdAndUserEmail(session.getProjectId(), userId)
                                .flatMap(access -> projectRepository.findById(session.getProjectId())
                                        .flatMap(template -> {
                                            if (access.getStartedAt() != null && template.getEstimatedMinutes() > 0) {
                                                long minutesPassed = java.time.temporal.ChronoUnit.MINUTES.between(access.getStartedAt(), java.time.LocalDateTime.now());
                                                if (minutesPassed >= template.getEstimatedMinutes()) {
                                                    return Mono.error(ApiException.forbidden("Interview time has expired."));
                                                }
                                            }
                                            return Mono.just(session);
                                        })).defaultIfEmpty(session);
                    }
                    return Mono.just(session);
                })
```
*   **Crucial Interview Logic**: Every time the frontend fetches the session, it checks the timer.
*   It calculates `minutesPassed` using Java 8 `ChronoUnit`.
*   If the candidate exceeds `template.getEstimatedMinutes()`, the API abruptly starts throwing 403 Forbidden, locking them out of the IDE instantly.

```java
    public Mono<ProjectResponse> updateFileContent(String sessionId, String filePath, FileContentRequest request, String userId) {
        return projectSessionRepository.findById(sessionId)
                // ... auth checks ...
                .flatMap(session -> {
                    String decodedPath = filePath.replace("%2F", "/");
                    return dockerTerminalService.updateFileInContainer(sessionId, decodedPath, request.content())
                            .thenReturn(toResponse(session));
                });
    }
```
*   `updateFileContent()`: Intercepts code changes. Decodes the URL-encoded path, and uses `dockerTerminalService` to run a bash command (`cat << 'EOF' > file`) directly inside the candidate's running Docker container.

```java
    public Mono<ProjectResponse> submitProjectSession(String sessionId, String userId) {
        return projectSessionRepository.findById(sessionId)
                // ... auth checks ...
                .flatMap(session -> {
                    if ("PRACTICE".equals(session.getUserRole()) && session.getProjectId() != null) {
                        return practiceUserRepository.findById(userId)
                                .flatMap(user -> projectAccessRepository.findByRecruiterProjectIdAndUserEmail(session.getProjectId(), user.getEmail()))
                                .flatMap(access -> {
                                    if (access.getActive() != 1) return Mono.error(ApiException.forbidden("contact admin ur access is revoked"));
                                    // ...
                                });
                    }
                    session.setStatus("SUBMITTED");
                    session.setSubmittedAt(LocalDateTime.now());
                    return projectSessionRepository.save(session);
                });
    }
```
*   `submitProjectSession()`: Marks the session as `SUBMITTED`, freezing it permanently.

```java
    public Flux<ProjectResponse> getUserProjectSessions(String userId) {
        return projectSessionRepository.findByUserId(userId).map(this::toResponse);
    }
```
*   `getUserProjectSessions()`: Retrieves all project sessions associated with the specified user ID.
*   `projectSessionRepository.findByUserId(userId)`: Queries the MongoDB repository for sessions matching the user ID.
*   `.map(this::toResponse)`: Maps each `ProjectSession` document into a `ProjectResponse` DTO using `toResponse()`.

```java
    public Mono<String> getFileContent(String sessionId, String filePath, String userId) {
        return projectSessionRepository.findById(sessionId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Project Session not found")))
                .flatMap(session -> {
                    if (!session.getUserId().equals(userId)) {
                        return Mono.error(ApiException.forbidden("Access denied"));
                    }
                    String decodedPath = filePath.replace("%2F", "/");
                    return dockerTerminalService.getFileContent(sessionId, decodedPath);
                });
    }
```
*   `getFileContent()`: Retrieves the string content of a specific file in the active coding container.
*   `projectSessionRepository.findById(sessionId)`: Finds the session.
*   `if (!session.getUserId().equals(userId))`: Rejects access if session does not belong to the user.
*   `filePath.replace("%2F", "/")`: Decodes URL-encoded paths.
*   `dockerTerminalService.getFileContent(...)`: Instructs the terminal service to read the file directly from the running Docker container sandbox.

```java
    public Mono<List<String>> getFileTree(String sessionId, String userId) {
        return projectSessionRepository.findById(sessionId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Project Session not found")))
                .flatMap(session -> {
                    if (!session.getUserId().equals(userId)) {
                        return Mono.error(ApiException.forbidden("Access denied"));
                    }
                    return dockerTerminalService.getFileTree(sessionId);
                });
    }
```
*   `getFileTree()`: Retrieves the full file tree list from the active coding container.
*   `projectSessionRepository.findById(sessionId)`: Finds the session.
*   `if (!session.getUserId().equals(userId))`: Rejects if session ownership mismatch.
*   `dockerTerminalService.getFileTree(sessionId)`: Reads directory structures from running Docker sandbox.

```java
    public Mono<ProjectResponse> updateTimer(String sessionId, long elapsedSeconds, String userId) {
        return projectSessionRepository.findById(sessionId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Project Session not found")))
                .flatMap(session -> {
                    if (!session.getUserId().equals(userId)) {
                        return Mono.error(ApiException.forbidden("Access denied"));
                    }
                    session.setElapsedSeconds(elapsedSeconds);
                    session.setUpdatedAt(LocalDateTime.now());
                    return projectSessionRepository.save(session);
                })
                .map(this::toResponse);
    }
```
*   `updateTimer()`: Periodically updates the candidate's elapsed time tracker.
*   `projectSessionRepository.findById(sessionId)`: Finds the session.
*   `if (!session.getUserId().equals(userId))`: Validates ownership.
*   `session.setElapsedSeconds(elapsedSeconds)`: Updates counter.
*   `session.setUpdatedAt(...)`: Updates timestamp.
*   `projectSessionRepository.save(session)`: Persists in database and maps to response.

```java
    private ProjectResponse toResponse(ProjectSession session) {
        java.util.List<com.mutex.project.dto.LlmOptionPublic> publicOptions = null;
        if (session.getLlmOptions() != null) {
            publicOptions = session.getLlmOptions().stream()
                .map(opt -> new com.mutex.project.dto.LlmOptionPublic(opt.getId(), opt.getProvider(), opt.getModel()))
                .toList();
        }
        return new ProjectResponse(
                session.getId(), session.getUserId(), session.getUserRole(),
                session.getProjectId(), session.getName(), session.getDescription(),
                session.getProjectS3Key(), session.getDockerFilePath(),
                session.getStatus(), session.getElapsedSeconds(), session.getCreatedAt(),
                session.getUpdatedAt(), session.getSubmittedAt(), publicOptions
        );
    }
```
*   `toResponse()`: Private mapper helper mapping `ProjectSession` model to `ProjectResponse` DTO.


---

## 4. `ProjectGeneratorService.java`

Handles communication with OpenAI to generate structured coding projects.

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class ProjectGeneratorService {
    @Value("${ai.openai.api-key:}")
    private String openAiApiKey;
    
    // ...
```
*   Pulls the OpenAI API key and models from `application.yml`.

```java
    public Mono<Project> generateProject(String description, String dockerImage, String difficulty, String category, String language, boolean isPublic, String ownerId, String openAiApiKey, String model) {
        if (openAiApiKey == null || openAiApiKey.isEmpty()) {
            return Mono.error(ApiException.badRequest("OpenAI API key not configured"));
        }
        if (model == null || model.isEmpty()) {
            return Mono.error(ApiException.badRequest("OpenAI model not configured for generation"));
        }

        String systemPrompt = buildGenerationSystemPrompt();
        String userPrompt = buildGenerationUserPrompt(description, dockerImage, difficulty, category, language);

        return callOpenAI(systemPrompt, userPrompt, openAiApiKey, model)
                .flatMap(aiResponse -> parseAndSaveProject(aiResponse, dockerImage, difficulty, category, language, isPublic, ownerId));
    }
```
*   `generateProject()`: Orchestrates the AI flow. Accepts method-level `openAiApiKey` and `model` configurations passed down from the controller.
*   `if (openAiApiKey == null ...)`: Validates that an API key was supplied.
*   `if (model == null ...)`: Validates that a model was selected.
*   `callOpenAI(...)`: Invokes the LLM completion service with the specified model and credentials.

```java
    private String buildGenerationSystemPrompt() {
        return """
                You are an expert software engineer...
                Respond ONLY with a valid JSON object in this exact format:
                {
                  "name": "Project name",
                  ...
                }
                """;
    }
```
*   `buildGenerationSystemPrompt()`: A hardcoded prompt instructing the LLM to return strict, parseable JSON containing files and testcases.

```java
    private String buildGenerationUserPrompt(String description, String dockerImage, String difficulty, String category, String language) {
        return "Create a coding project based on this description:\n\n" +
                description + "\n\n" +
                "Docker image: " + (dockerImage != null ? dockerImage : "node:20-alpine") + "\n" +
                "Difficulty: " + (difficulty != null ? difficulty : "MEDIUM") + "\n" +
                "Category: " + (category != null ? category : "fullstack") + "\n" +
                "Language: " + (language != null ? language : "javascript") + "\n\n" +
                "Generate realistic starter files with bugs that need fixing.";
    }
```
*   `buildGenerationUserPrompt()`: Private helper compiling custom parameters into a formatted string query for OpenAI, substituting default values where necessary.

```java
    @SuppressWarnings("unchecked")
    private Mono<String> callOpenAI(String systemPrompt, String userPrompt, String openAiApiKey, String model) {
        WebClient client = WebClient.builder()
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + openAiApiKey)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
        List<Map<String, String>> messages = List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)
        );
        Map<String, Object> requestBody = Map.of(
                "model", model,
                "messages", messages,
                "max_tokens", 4096,
                "temperature", 0.7
        );

        return client.post()
                .uri("https://api.openai.com/v1/chat/completions")
                .bodyValue(requestBody)
                .retrieve()
                .bodyToMono(Map.class)
                .map(response -> {
                    List<Map<String, Object>> choices = (List<Map<String, Object>>) response.get("choices");
                    return (String) ((Map<String, Object>) choices.get(0).get("message")).get("content");
                });
    }
```
*   `callOpenAI()`: Uses Spring `WebClient` to make a non-blocking HTTP POST request to the OpenAI REST API. Passes the method-level `openAiApiKey` and `model` parameters.
*   `WebClient.builder()`: Builds a non-blocking client instance.
*   `defaultHeader(...)`: Sets Authorization bearer and Content-Type headers dynamically.
*   `messages`: Construct list containing system and user prompts.
*   `requestBody`: Map representation of request JSON payload.
*   `uri("https://api.openai.com/v1/chat/completions")`: Direct target endpoint for OpenAI completions.
*   `bodyToMono(Map.class)`: Decodes response body reactive stream into a Map representation.
*   `choices.get(0)`: Extracts the first completion choice returned by the model.

```java
    private Mono<Project> parseAndSaveProject(String aiResponse, ...) {
        try {
            String json = aiResponse;
            if (aiResponse.contains("```json")) {
                json = aiResponse.substring(aiResponse.indexOf("```json") + 7, aiResponse.lastIndexOf("```")).trim();
            }
```
*   `parseAndSaveProject()`: Sanitization step. LLMs often wrap JSON in markdown blocks (` ```json `). This strips the markdown so Jackson can parse the raw string.

```java
            Project project = Project.builder() // ... maps fields ... .build();
            return projectRepository.save(project)
                    .flatMap(savedProject -> {
                        if (projectFiles.isEmpty()) return Mono.just(savedProject);
                        return createZipFromMemory(savedProject.getId(), projectFiles)
                                .flatMap(key -> {
                                    savedProject.setProjectS3Key(key);
                                    return projectRepository.save(savedProject);
                                });
                    });
        }
```
*   Maps the parsed JSON into a MongoDB `Project` entity.
*   Calls `createZipFromMemory()` to package the AI-generated code strings into an actual ZIP file on the hard drive, then updates the MongoDB document with the file path (`projectS3Key`).

```java
    private Mono<String> createZipFromMemory(String id, List<ProjectFile> files) {
        return Mono.fromCallable(() -> {
            java.nio.file.Path path = java.nio.file.Paths.get(STORAGE_DIR, PROJECTS_DIR, id + ".zip");
            // ... creates directories ...
            try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(path.toFile()))) {
                for (ProjectFile file : files) {
                    java.util.zip.ZipEntry zipEntry = new java.util.zip.ZipEntry(file.getPath());
                    zos.putNextEntry(zipEntry);
                    zos.write(file.getContent().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    zos.closeEntry();
                }
            }
            return key;
        }).subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic());
    }
```
*   `createZipFromMemory()`: Opens a `ZipOutputStream`. Iterates through the AI-generated file list, creates a `ZipEntry` for each, and writes the raw text bytes into the archive.
*   Because file I/O blocks threads, `.subscribeOn(Schedulers.boundedElastic())` pushes this operation to a background pool.

---

## 5. DTOs and Models

### Models (Database Entities)
*   **`Project.java`**: The master template. Fields: `id`, `name`, `description`, `readme`, `difficulty`, `tags`, `languages`, `category`, `projectS3Key` (ZIP path), `dockerFilePath`, `testCases` (HashMap of commands/expected outputs), `estimatedMinutes`, `isPublic`, `ownerId`, `indexingStatus` (Enum/String: `NONE`, `IN_PROGRESS`, `COMPLETED`, `FAILED`), `llmOptions` (List of `LlmOption`).
*   **`ProjectSession.java`**: A transient workspace. Fields: `id`, `userId`, `userRole`, `projectId` (link to template), `projectS3Key`, `testCases`, `dockerFilePath`, `status` (`ACTIVE`/`SUBMITTED`), `elapsedSeconds`, `submittedAt`, `llmOptions` (List of `LlmOption`).
*   **`LlmOption.java`**: Represents a configured language model provider. Fields: `id`, `provider`, `model`, `apiKey`, `temperature`, `systemPrompt`, `createdAt`, `updatedAt`.

### Repositories
*   **`ProjectRepository.java`**: Queries by `ownerId`, `isPublic`, and `status`.
*   **`ProjectSessionRepository.java`**: Queries by `userId`, or by `projectId` & `status` (to find candidates currently taking a test).

### DTOs
*   **`CreateProjectRequest.java`**, **`FileContentRequest.java`**: Standard payloads for REST serialization.
*   **`ProjectResponse.java`**: Extended to contain a mapped list of public-facing `LlmOptionPublic` records (excluding sensitive credentials like API keys).
*   **`LlmOptionPublic.java`**: A sanitized public view of a language model. Fields: `id`, `provider`, `model`.
