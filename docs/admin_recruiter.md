# Java-Level Module Deep Dive: `admin_recruiter`

This document provides the exact line-by-line, code-block style explanation of the **Admin and Recruiter** module, covering every file and every method responsible for dashboard operations, project management, and screen recording tracking.

---

## 1. `AdminController.java`

The `AdminController` provides super-user capabilities to manage platform data. All endpoints are protected by `ROLE_ADMIN` via `SecurityConfig`.

```java
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@Slf4j
public class AdminController {
    private final ProjectService projectService;
    private final ProjectGeneratorService projectGeneratorService;
    private final RecruiterUserRepository recruiterUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final LocalStorageService localStorageService;
```
*   `@RestController`: Marks this class to serve REST API responses.
*   `@RequestMapping("/api/admin")`: Base URL for all admin operations.
*   Dependency Injection brings in all required services.

```java
    @PostMapping(value = "/projects/{id}/upload", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ApiResponse<Map<String, String>>> uploadProjectFiles(
            @PathVariable String id,
            @RequestPart("file") org.springframework.http.codec.multipart.FilePart file) {
        return localStorageService.saveProjectZip(id, file)
                .flatMap(key ->
                        projectService.getProjectById(id, true, null)
                                .flatMap(existing -> {
                                    existing.setProjectS3Key(key);
                                    return projectService.saveProject(existing);
                                })
                                .thenReturn(ApiResponse.success("Files uploaded", Map.of("key", key)))
                );
    }
```
*   `uploadProjectFiles()`: Uploads a ZIP file for a project template.
*   `localStorageService.saveProjectZip()`: Streams the multipart file to disk/S3.
*   `projectService.getProjectById(id, true, null)`: Fetches the project. The `true` bypasses standard ownership checks because admins can access any project.
*   Sets the `projectS3Key` and saves the entity back to MongoDB.

```java
    @GetMapping("/projects/{id}/files-tree")
    public Mono<ApiResponse<List<String>>> getProjectFilesTree(@PathVariable String id) {
        String key = "projects/" + id + ".zip";
        List<String> tree = localStorageService.getZipFileTree(key);
        return Mono.just(ApiResponse.success("File tree retrieved", tree));
    }
```
*   `getProjectFilesTree()`: Retrieves the directory structure inside the uploaded ZIP.

```java
    @PostMapping("/projects/generate")
    public Mono<ApiResponse<Project>> generateProject(@RequestBody Map<String, String> request) {
        String description = request.get("description");
        String dockerImage = request.get("dockerImage");
        String difficulty = request.get("difficulty");
        String category = request.get("category");
        String language = request.get("language");
        String apiKey = request.get("apiKey");
        String model = request.getOrDefault("model", "gpt-4o");
        // isPublic = true, ownerId = null for Admins
        return projectGeneratorService.generateProject(description, dockerImage, difficulty, category, language, true, null, apiKey, model)
                .map(ApiResponse::success);
    }
```
*   `generateProject()`: Uses the AI generator service to build a project from a prompt.
*   `request.get(...)`: Extracts configuration variables from the JSON request body.
*   `request.getOrDefault("model", "gpt-4o")`: Extracts the requested AI model, defaulting to "gpt-4o" if not specified.
*   `projectGeneratorService.generateProject(...)`: Passes all parameters, including the optional API key and model identifier, with `isPublic=true` and `ownerId=null` because admin-generated projects are globally available templates.


```java
    @GetMapping("/projects/{id}/file-content")
    public Mono<ApiResponse<String>> getProjectFileContent(
            @PathVariable String id,
            @RequestParam String path) {
        String key = "projects/" + id + ".zip";
        String content = localStorageService.getZipFileContent(key, path);
        if (content == null) {
            return Mono.just(ApiResponse.success("Not found or binary file", ""));
        }
        return Mono.just(ApiResponse.success("File content", content));
    }
```
*   `getProjectFileContent()`: Reads a specific file out of the ZIP archive. Returns an empty string if it's a binary file or not found.

```java
    @GetMapping("/projects")
    public Flux<Project> listAllProjects() {
        return projectService.getAdminTemplatesIncludingInactive();
    }
```
*   `listAllProjects()`: Admin view of all projects, including those marked as `ARCHIVED` or `INACTIVE`.

```java
    @PostMapping("/projects")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<ApiResponse<Project>> createProject(@RequestBody Project project) {
        if (project.getId() == null || project.getId().isBlank()) {
            project.setId(UUID.randomUUID().toString());
        }
        if (project.getTestCases() == null) project.setTestCases(new HashMap<>());
        if (project.getTags() == null) project.setTags(new ArrayList<>());

        project.setPublic(true);
        project.setOwnerId(null);

        return projectService.saveProject(project)
                .map(saved -> ApiResponse.success("Project created", saved));
    }
```
*   `createProject()`: Manually creates a new global template. Forces `isPublic = true` and `ownerId = null`.

```java
    @PutMapping("/projects/{id}")
    public Mono<ApiResponse<Project>> updateProject(
            @PathVariable String id,
            @RequestBody Project project) {
        return projectService.getProjectById(id, true, null)
                .flatMap(existing -> {
                    if (project.getName() != null) existing.setName(project.getName());
                    if (project.getDescription() != null) existing.setDescription(project.getDescription());
                    if (project.getReadme() != null) existing.setReadme(project.getReadme());
                    if (project.getDifficulty() != null) existing.setDifficulty(project.getDifficulty());
                    if (project.getTags() != null) existing.setTags(project.getTags());
                    if (project.getLanguages() != null) existing.setLanguages(project.getLanguages());
                    if (project.getCategory() != null) existing.setCategory(project.getCategory());
                    if (project.getProjectS3Key() != null) existing.setProjectS3Key(project.getProjectS3Key());
                    if (project.getTestCases() != null) existing.setTestCases(project.getTestCases());
                    if (project.getDockerFilePath() != null) existing.setDockerFilePath(project.getDockerFilePath());
                    if (project.getEstimatedMinutes() > 0) existing.setEstimatedMinutes(project.getEstimatedMinutes());
                    if (project.getOrder() >= 0) existing.setOrder(project.getOrder());
                    if (project.getStatus() != null) existing.setStatus(project.getStatus());
                    return projectService.saveProject(existing);
                })
                .map(saved -> ApiResponse.success("Project updated", saved));
    }
```
*   `updateProject()`: Exposes a PUT endpoint `/api/admin/projects/{id}` to update project configurations.
*   `@PathVariable String id`: Extracts the target project ID from the request URI path.
*   `@RequestBody Project project`: Receives the updated project entity properties from the request body.
*   `projectService.getProjectById(id, true, null)`: Fetches the existing project from MongoDB, using `true` to bypass ownership checks.
*   `if (project.getX() != null) existing.setX(...)`: Individually maps non-null payload fields (name, description, readme, difficulty, tags, languages, category, projectS3Key, testCases, dockerFilePath, estimatedMinutes, order, status) to avoid overwriting existing properties with nulls.
*   `projectService.saveProject(existing)`: Saves the modified entity back to MongoDB.
*   `map(saved -> ...)`: Wraps the updated and saved project in a successful `ApiResponse` container.


```java
    @PatchMapping("/projects/{id}/toggle")
    public Mono<ApiResponse<Project>> toggleActive(@PathVariable String id) {
        return projectService.getProjectById(id, true, null)
                .flatMap(p -> {
                    p.setStatus(p.getStatus().equals("ACTIVE") ? "ARCHIVED" : "ACTIVE");
                    return projectService.saveProject(p);
                })
                .map(p -> ApiResponse.success("Project status toggled", p));
    }
```
*   `toggleActive()`: Toggles a project's visibility between `ACTIVE` and `ARCHIVED`.

```java
    @DeleteMapping("/projects/{id}")
    public Mono<ApiResponse<Void>> deleteProject(@PathVariable String id) {
        return projectService.deleteProject(id, true, null)
                .thenReturn(ApiResponse.success("Project deleted", null));
    }
```
*   `deleteProject()`: Triggers a hard or soft delete of the project via the service.

```java
    @PutMapping("/projects/{id}/testcases/{tcId}")
    public Mono<ApiResponse<Project>> upsertTestCase(
            @PathVariable String id, @PathVariable String tcId,
            @RequestBody Map<String, Object> testCase) {
        return projectService.getProjectById(id, true, null)
                .flatMap(p -> {
                    Map<String, Object> tcs = p.getTestCases();
                    if (tcs == null) tcs = new HashMap<>();
                    testCase.put("id", tcId);
                    tcs.put(tcId, testCase);
                    p.setTestCases(tcs);
                    return projectService.saveProject(p);
                })
                .map(saved -> ApiResponse.success("Test case saved", saved));
    }
```
*   `upsertTestCase()`: Maps to PUT `/api/admin/projects/{id}/testcases/{tcId}` to save/update a specific test case within the project.
*   `@PathVariable String id`: Extracts the project identifier from the path.
*   `@PathVariable String tcId`: Extracts the testcase identifier from the path.
*   `@RequestBody Map<String, Object> testCase`: Captures the testcase properties as a generic Map.
*   `projectService.getProjectById(id, true, null)`: Retrieves the target project, bypassing admin scope constraints.
*   `p.getTestCases()`: Reads the existing testcases map on the project.
*   `if (tcs == null) tcs = new HashMap<>()`: Reconstructs the map if null.
*   `testCase.put("id", tcId)`: Explicitly anchors the key within the test case payload.
*   `tcs.put(tcId, testCase)`: Appends or replaces the key-value pair.
*   `p.setTestCases(tcs)`: Updates the project with the mutated testcase dictionary.
*   `projectService.saveProject(p)`: Commits the updated project document to MongoDB.
*   `map(saved -> ...)`: Transforms the result to a successful `ApiResponse` envelope containing the saved project.


```java
    @DeleteMapping("/projects/{id}/testcases/{tcId}")
    public Mono<ApiResponse<Project>> deleteTestCase(
            @PathVariable String id, @PathVariable String tcId) {
        return projectService.getProjectById(id, true, null)
                .flatMap(p -> {
                    if (p.getTestCases() != null) p.getTestCases().remove(tcId);
                    return projectService.saveProject(p);
                })
                .map(saved -> ApiResponse.success("Test case deleted", saved));
    }
```
*   `deleteTestCase()`: Maps to DELETE `/api/admin/projects/{id}/testcases/{tcId}` to delete a specific testcase.
*   `@PathVariable String id`: Extracts project ID from path.
*   `@PathVariable String tcId`: Extracts testcase ID from path to delete.
*   `projectService.getProjectById(id, true, null)`: Fetches the project template bypassing access restrictions.
*   `if (p.getTestCases() != null) p.getTestCases().remove(tcId)`: Safely removes the test case from the Map by key.
*   `projectService.saveProject(p)`: Saves the modified project back to MongoDB.
*   `map(saved -> ...)`: Maps the saved project to a success response envelope.


```java
    @GetMapping("/recruiters")
    public Flux<RecruiterUser> listRecruiters() {
        return recruiterUserRepository.findAll()
                .map(r -> {
                    r.setPasswordHash(null);
                    return r;
                });
    }
```
*   `listRecruiters()`: Fetches all recruiters. Critically strips the `passwordHash` before sending to the frontend.

```java
    @PostMapping("/recruiters")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<ApiResponse<RecruiterUser>> createRecruiter(@RequestBody CreateRecruiterRequest req) {
        return recruiterUserRepository.existsByCompanyEmail(req.companyEmail())
                .flatMap(exists -> {
                    if (exists) return Mono.error(ApiException.conflict("Email already registered"));
                    RecruiterUser r = RecruiterUser.builder()
                            .id(UUID.randomUUID().toString())
                            .name(req.name())
                            .companyEmail(req.companyEmail())
                            .passwordHash(passwordEncoder.encode(req.password()))
                            .companyName(req.companyName() != null ? req.companyName() : "")
                            .companyWebsite(req.companyWebsite() != null ? req.companyWebsite() : "")
                            .role(UserRole.RECRUITER)
                            .emailVerified(true)
                            .createdAt(LocalDateTime.now())
                            .updatedAt(LocalDateTime.now())
                            .build();
                    return recruiterUserRepository.save(r);
                })
                .map(saved -> {
                    saved.setPasswordHash(null);
                    return ApiResponse.success("Recruiter created", saved);
                });
    }
```
*   `createRecruiter()`: Allows an Admin to manually bypass OTP flows and forcefully create a new Recruiter account.
*   `@ResponseStatus(HttpStatus.CREATED)`: Returns HTTP 201 Created status on success.
*   `recruiterUserRepository.existsByCompanyEmail(...)`: Confirms uniqueness of recruiter's email.
*   `ApiException.conflict(...)`: Raises an HTTP 409 error if the email is already registered.
*   `passwordEncoder.encode(req.password())`: Encrypts the raw password string.
*   `RecruiterUser.builder()`: Hydrates the entity model properties.
*   `role(UserRole.RECRUITER)`: Formally sets the user's authorization role.
*   `emailVerified(true)`: Sets verification status to true directly.
*   `recruiterUserRepository.save(r)`: Persists the recruiter entity in MongoDB.
*   `saved.setPasswordHash(null)`: Strips the password hash from the successful response payload.


```java
    @DeleteMapping("/recruiters/{id}")
    public Mono<ApiResponse<Void>> deleteRecruiter(@PathVariable String id) {
        return recruiterUserRepository.findById(id)
                .doOnNext(r -> {
                    r.setActive(0);
                    r.setCompanyEmail(r.getCompanyEmail() + "_deleted_" + System.currentTimeMillis());
                })
                .flatMap(recruiterUserRepository::save)
                .thenReturn(ApiResponse.success("Recruiter removed", null));
    }
```
*   `deleteRecruiter()`: **Soft Delete Mechanism**. It sets `active = 0`. It also alters the `companyEmail` by appending `_deleted_TIMESTAMP`. This frees up the original email in MongoDB's unique index, allowing the recruiter to sign up again later if needed.

```java
    @GetMapping("/tenant-admins")
    public Flux<TenantUser> listTenantAdmins() {
        return tenantUserRepository.findAll()
                .map(t -> {
                    t.setPasswordHash(null);
                    return t;
                });
    }
```
*   `listTenantAdmins()`: Fetches all tenant administrators. Strips the `passwordHash` before sending to the frontend.

```java
    @PostMapping(value = "/tenant-admins", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<ApiResponse<TenantUser>> createTenantAdmin(
            @RequestPart("email") org.springframework.http.codec.multipart.FormFieldPart emailPart,
            @RequestPart("phone") org.springframework.http.codec.multipart.FormFieldPart phonePart,
            @RequestPart("companyName") org.springframework.http.codec.multipart.FormFieldPart companyNamePart,
            @RequestPart("file") org.springframework.http.codec.multipart.FilePart filePart) {
        
        String email = emailPart.value();
        String phone = phonePart.value();
        String companyName = companyNamePart.value();

        return tenantUserRepository.existsByEmail(email)
                .flatMap(exists -> {
                    if (exists) return Mono.error(ApiException.conflict("Email already registered"));
                    String tenantId = UUID.randomUUID().toString();
                    String originalFilename = filePart.filename();
                    String extension = originalFilename.contains(".") ? originalFilename.substring(originalFilename.lastIndexOf(".")) : "";
                    
                    return localStorageService.saveLogo(tenantId, filePart, extension)
                            .flatMap(logoKey -> {
                                String resetToken = jwtService.generateToken(tenantId, email, "ONBOARDING");
                                TenantUser user = TenantUser.builder()
                                        .id(tenantId)
                                        .email(email)
                                        .phone(phone)
                                        .companyName(companyName)
                                        .companyLogoKey(logoKey)
                                        .role(UserRole.TENANT_ADMIN)
                                        .emailVerified(false)
                                        .createdAt(LocalDateTime.now())
                                        .updatedAt(LocalDateTime.now())
                                        .build();
                                return tenantUserRepository.save(user)
                                        .flatMap(saved -> otpService.sendTenantOnboardingEmail(email, resetToken).thenReturn(saved));
                            });
                })
                .map(saved -> {
                    saved.setPasswordHash(null);
                    return ApiResponse.success("Tenant Admin created successfully", saved);
                });
    }
```
*   `@PostMapping(value = "/tenant-admins", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)`: Configures a POST mapping for `/api/admin/tenant-admins` accepting `multipart/form-data` requests.
*   `@RequestPart(...) FormFieldPart`: Ingests standard textual form fields (`emailPart`, `phonePart`, `companyNamePart`) as reactive parts.
*   `@RequestPart("file") FilePart`: Extracts the uploaded company logo binary file part.
*   `emailPart.value()`: Resolves the underlying string values from form fields synchronously.
*   `tenantUserRepository.existsByEmail(email)`: Validates that the email has not already been registered to another tenant administrator.
*   `ApiException.conflict("Email already registered")`: Aborts with HTTP 409 Conflict if email is not unique.
*   `originalFilename.substring(originalFilename.lastIndexOf("."))`: Safely extracts file extension to preserve it on the storage server.
*   `localStorageService.saveLogo(tenantId, filePart, extension)`: Saves the image stream to disk/S3 under key path `logos/{tenantId}{extension}`.
*   `jwtService.generateToken(tenantId, email, "ONBOARDING")`: Creates a JWT reset token containing the onboarding target role constraint.
*   `TenantUser.builder()`: Builds a `TenantUser` record setting default properties (verified: false, role: TENANT_ADMIN).
*   `tenantUserRepository.save(user)`: Commits the new user to MongoDB.
*   `otpService.sendTenantOnboardingEmail(email, resetToken)`: Sends an email link containing the onboarding token.
*   `saved.setPasswordHash(null)`: Ensures the password hash is excluded from the HTTP API response.

---

## 2. `RecruiterController.java`

Handles all operations for recruiters managing their private projects and candidates.

```java
@RestController
@RequestMapping("/api/recruiter")
@RequiredArgsConstructor
@Slf4j
@SecurityRequirement(name = "Bearer Authentication")
public class RecruiterController {
    private final com.mutex.ai.service.LlmModelFetchService llmModelFetchService;
    private final ProjectService projectService;
    private final ProjectGeneratorService projectGeneratorService;
    private final ScreenRecordingService screenRecordingService;
    private final com.mutex.config.LocalStorageService localStorageService;
    private final com.mutex.terminal.service.DockerTerminalService dockerTerminalService;
    private final com.mutex.terminal.handler.TerminalWebSocketHandler terminalWebSocketHandler;
    private final com.mutex.project.repository.ProjectSessionRepository projectSessionRepository;
    private final com.mutex.terminal.repository.TerminalSessionRepository terminalSessionRepository;
```
*   `llmModelFetchService`: Injects the service responsible for querying LLM models.
*   `projectService`: Injects the service that provides CRUD operations on projects.
*   `projectGeneratorService`: Injects the service that handles automated AI project templates generation.
*   `screenRecordingService`: Injects the service managing candidate recording tracking.
*   `localStorageService`: Injects the service handling storage tasks (ZIP/recording chunks).
*   `dockerTerminalService`: Injects the service controlling docker container environment synchronizations.
*   `terminalWebSocketHandler`: Injects the handler used to push file tree refresh commands over websockets.
*   `projectSessionRepository`: Injects the MongoDB repository tracking active candidate exams.
*   `terminalSessionRepository`: Injects the repository for terminal connection state management.


```java
    @PostMapping("/llm/models/fetch")
    @Operation(summary = "Fetch available models from LLM provider")
    public Mono<ApiResponse<List<com.mutex.recruiter.dto.LlmModelDto>>> fetchModels(@RequestBody com.mutex.recruiter.dto.FetchModelsRequest request) {
        return llmModelFetchService.fetchModels(request.getProvider(), request.getApiKey(), request.getEndpoint())
                .map(ApiResponse::success);
    }
```
*   `fetchModels()`: Fetches dynamically supported models directly from the selected LLM provider.
*   `llmModelFetchService.fetchModels(...)`: Queries provider-specific metadata endpoints using the recruiter's supplied API credentials and returns model identifiers with context lengths.

```java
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
        return projectGeneratorService.generateProject(description, dockerImage, difficulty, category, language, false, authentication.getName(), apiKey, model)
                .map(ApiResponse::success);
    }
```
*   `generateProject()`: AI generation route. Maps incoming challenge descriptions and options.
*   `apiKey` & `model`: Optional inputs to customize the LLM client that generates the project template.
*   `projectGeneratorService.generateProject(...)`: Generates boilerplate, tests, and configurations, passing `isPublic=false` and `ownerId=authentication.getName()` to guarantee ownership scopes are locked to this recruiter.

```java
    @GetMapping("/projects")
    public Mono<ApiResponse<List<Project>>> getProjects(Authentication authentication) {
        return projectService.getProjects(false, authentication.getName())
                .collectList()
                .map(ApiResponse::success);
    }
```
*   `getProjects()`: Uses `authentication.getName()` (the Recruiter's ID) to only fetch their personal projects.

*(The standard CRUD endpoints—`createProject`, `getProject`, `updateProject`, `deleteProject`—all follow this exact pattern of passing `authentication.getName()` down to `ProjectService` for IDOR protection.)*

```java
    @PostMapping(value = "/projects/{projectId}/upload", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ApiResponse<Map<String, String>>> uploadProjectFiles(
            @PathVariable String projectId,
            @RequestPart("file") org.springframework.http.codec.multipart.FilePart file,
            Authentication authentication) {
        return projectService.getProjectById(projectId, false, authentication.getName())
                .flatMap(project -> localStorageService.saveProjectZip(projectId, file)
                        .flatMap(key ->
                                projectService.getProjectById(projectId, false, authentication.getName())
                                        .flatMap(existing -> {
                                            existing.setProjectS3Key(key);
                                            return projectService.saveProject(existing);
                                        })
                                        .flatMap(savedProject ->
                                                projectSessionRepository.findByProjectIdAndStatus(projectId, "ACTIVE")
                                                        .flatMap(session -> {
                                                            session.setProjectS3Key(key);
                                                            return projectSessionRepository.save(session)
                                                                    .then(terminalSessionRepository.findFirstBySessionIdAndStatusOrderByCreatedAtDesc(session.getId(), "RUNNING"))
                                                                    .flatMap(ts -> dockerTerminalService.extractS3ZipToContainer(ts.getContainerId(), key));
                                                        })
                                                        .collectList()
                                        )
                                        .thenReturn(ApiResponse.success("Files uploaded", Map.of("key", key)))
                        )
                );
    }
```
*   `uploadProjectFiles()`: This has incredibly complex background synchronization logic.
*   1. Verifies that the recruiter has ownership/access to the project by querying `projectService.getProjectById` prior to writing any data.
*   2. Saves the uploaded ZIP file using `localStorageService.saveProjectZip()`.
*   3. Re-fetches the project entity and updates the `projectS3Key` field.
*   4. Queries all **Active Candidate Sessions** currently taking this test (`findByProjectIdAndStatus(..., "ACTIVE")`).
*   5. Pushes the new ZIP directly into their running Docker containers using `dockerTerminalService.extractS3ZipToContainer()`. This allows live updates to candidate exams without restarting their environments!

```java
    @PutMapping("/projects/{projectId}/files")
    public Mono<ApiResponse<Void>> updateProjectFile(
            @PathVariable String projectId,
            @RequestParam String path,
            @Valid @RequestBody com.mutex.project.dto.FileContentRequest request,
            Authentication authentication) {
        String key = "projects/" + projectId + ".zip";
        return localStorageService.updateFileInZip(key, path, request.content())
                .then(dockerTerminalService.syncFileUpdate(projectId, path, request.content()))
                .then(Mono.fromRunnable(() -> {
                    terminalWebSocketHandler.broadcastToProject(projectId, "{\"type\": \"refresh_files\"}");
                }))
                .thenReturn(ApiResponse.success("File updated and synced", null));
    }
```
*   `updateProjectFile()`: Modifies a single file inside the ZIP archive.
*   `@PathVariable String projectId`: Extracts the project identifier.
*   `@RequestParam String path`: Extracts the relative path of the file to modify.
*   `@RequestBody FileContentRequest request`: Wraps the new string contents of the target file.
*   `localStorageService.updateFileInZip(...)`: Persists the updated content into the static project template ZIP file.
*   `syncFileUpdate()`: Injects this specific file change directly into all running candidate Docker containers.
*   `terminalWebSocketHandler.broadcastToProject()`: Sends a WebSocket event to all candidates taking the test, forcing their browser IDEs to refresh the file tree.


```java
    @PostMapping("/projects/{projectId}/share")
    public Mono<ApiResponse<Void>> shareProject(
            @PathVariable String projectId,
            @Valid @RequestBody ShareProjectRequest request,
            Authentication authentication) {
        return projectService.shareProject(projectId, request, authentication.getName())
                .thenReturn(ApiResponse.successMessage("Project shared successfully"));
    }
```
*   `shareProject()`: Delegates to service to create `ProjectAccess` records and send SMTP invitation emails.
*   `@PathVariable String projectId`: Extracts the project identifier to share.
*   `@RequestBody ShareProjectRequest request`: Maps the target emails list and expiration configuration.
*   `projectService.shareProject(...)`: Persists project access metadata and fires invitations.

```java
    @PutMapping("/projects/{projectId}/access/{email}/revoke")
    public Mono<ApiResponse<Void>> revokeAccess(
            @PathVariable String projectId,
            @PathVariable String email,
            Authentication authentication) {
        return projectService.revokeAccess(projectId, email, authentication.getName())
                .thenReturn(ApiResponse.successMessage("Access revoked successfully"));
    }
```
*   `revokeAccess()`: Blocks a candidate from taking the test by setting `active=0` on their `ProjectAccess` record.
*   `@PathVariable String email`: Candidate email whose access is to be revoked.
*   `projectService.revokeAccess(...)`: Saves the revoked state and revokes any active tokens.

```java
    @PostMapping("/projects/{projectId}/settings/llm/{email}")
    public Mono<ApiResponse<UserLLMSettings>> updateLLMSettings(
            @PathVariable String projectId,
            @PathVariable String email,
            @Valid @RequestBody LLMSettingsRequest request,
            Authentication authentication) {
        return projectService.saveLLMSettings(projectId, email, request, authentication.getName())
                .map(ApiResponse::success);
    }
```
*   `updateLLMSettings()`: Allows recruiters to customize how strict the AI Copilot is for a specific candidate.
*   `@PathVariable String projectId`: Project identifier.
*   `@PathVariable String email`: Candidate email address.
*   `@RequestBody LLMSettingsRequest request`: Configured constraints (disable copilot, disable copy-paste, limit requests).


```java
    @GetMapping("/recordings/upload-url")
    public Mono<ApiResponse<Map<String, String>>> generateUploadUrl(
            @RequestParam String projectId,
            @RequestParam String userEmail,
            @RequestParam String chunkId,
            Authentication authentication) {
        return screenRecordingService.generateUploadUrl(projectId, userEmail, chunkId)
                .map(ApiResponse::success);
    }
```
*   `generateUploadUrl()`: The frontend browser hits this to figure out where to upload its next 5-second WebM screen recording chunk.
*   `@RequestParam String projectId`: Project ID parameter.
*   `@RequestParam String userEmail`: Candidate email address parameter.
*   `@RequestParam String chunkId`: Monotonically increasing sequence chunk ID.


```java
    @PostMapping(value = "/recordings/upload", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ApiResponse<Map<String, String>>> uploadRecordingChunk(
            @RequestParam String projectId,
            @RequestParam String userEmail,
            @RequestParam String chunkId,
            @RequestPart("file") org.springframework.http.codec.multipart.FilePart file,
            Authentication authentication) {
        long size = file.headers().getContentLength();
        return localStorageService.saveRecordingChunk(projectId, userEmail, chunkId, file)
                .flatMap(recordingS3Key -> screenRecordingService.saveChunkMetadata(projectId, userEmail, recordingS3Key, size > 0 ? size : 0)
                        .thenReturn(ApiResponse.success("Chunk uploaded", Map.of("recordingS3Key", recordingS3Key))));
    }
```
*   `uploadRecordingChunk()`: Receives a 5-second video blob, saves it to storage, and appends the metadata to the `ScreenRecording` tracking document in MongoDB. Note that ownership validation (`getProjectById` requiring Recruiter access) was removed so candidates can upload their chunks directly.
*   `@RequestPart("file") FilePart file`: The binary file part mapping the video chunk payload.
*   `localStorageService.saveRecordingChunk(...)`: Saves the WebM chunk locally.
*   `screenRecordingService.saveChunkMetadata(...)`: Commits/appends chunk tracking data reactively.


```java
    @GetMapping("/recordings/view")
    public Mono<org.springframework.http.ResponseEntity<org.springframework.core.io.Resource>> viewRecording(@RequestParam String key) {
        java.io.File file = localStorageService.getRecordingFile(key);
        org.springframework.core.io.Resource resource = new org.springframework.core.io.FileSystemResource(file);
        return Mono.just(
                org.springframework.http.ResponseEntity.ok()
                        .contentType(org.springframework.http.MediaType.parseMediaType("video/webm"))
                        .header("Accept-Ranges", "bytes")
                        .body(resource)
        );
    }
```
*   `viewRecording()`: Allows the recruiter to stream the video chunk back to their dashboard. It explicitly sets `Accept-Ranges: bytes` so the browser's video player can seek and buffer properly.

---

## 3. `ScreenRecordingService.java`

Handles the logic of tracking video chunks for candidate screen recordings.

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class ScreenRecordingService {
    private final ScreenRecordingRepository screenRecordingRepository;
    private final ProjectRepository projectRepository;
```

```java
    public Mono<Map<String, String>> generateUploadUrl(String projectId, String userEmail, String chunkId) {
        String safeEmail = userEmail.replace("@", "_at_").replace(".", "_");
        String recordingS3Key = "recordings/" + projectId + "/" + safeEmail + "/" + chunkId + ".webm";
        String url = "/api/recruiter/recordings/upload?projectId=" + projectId
                + "&userEmail=" + userEmail + "&chunkId=" + chunkId;
        return Mono.just(Map.of("uploadUrl", url, "recordingS3Key", recordingS3Key));
    }
```
*   `generateUploadUrl()`: Constructs a structured storage path for the chunks so they don't overwrite each other.

```java
    public Mono<Void> saveChunkMetadata(String projectId, String userEmail, String recordingS3Key, long chunkSizeBytes) {
        return projectRepository.findById(projectId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")))
                .flatMap(project -> {
                    String recruiterId = project.getOwnerId();
                    return screenRecordingRepository.findByRecruiterProjectIdAndUserEmailAndStatus(projectId, userEmail, "RECORDING")
                            .switchIfEmpty(Mono.defer(() -> {
                                ScreenRecording recording = ScreenRecording.builder()
                                        .id(UUID.randomUUID().toString())
                                        .recruiterId(recruiterId)
                                        .recruiterProjectId(projectId)
                                        .userEmail(userEmail)
                                        .s3ChunkKeys(new ArrayList<>())
                                        .totalSizeBytes(0L)
                                        .startedAt(LocalDateTime.now())
                                        .status("RECORDING")
                                        .build();
                                return screenRecordingRepository.save(recording);
                            }))
                            .flatMap(recording -> {
                                List<String> keys = recording.getS3ChunkKeys() != null ? new ArrayList<>(recording.getS3ChunkKeys()) : new ArrayList<>();
                                if (!keys.contains(recordingS3Key)) keys.add(recordingS3Key);
                                recording.setS3ChunkKeys(keys);
                                recording.setTotalSizeBytes(recording.getTotalSizeBytes() + chunkSizeBytes);
                                return screenRecordingRepository.save(recording);
                            });
                }).then();
    }
```
*   `saveChunkMetadata()`: 
*   1. Finds the project to fetch the Recruiter's ID.
*   2. Looks for an active `RECORDING` document in Mongo. If it doesn't exist, it creates it.
*   3. Appends the new `recordingS3Key` to an array list in the document. This array maintains the chronological order of chunks.
*   4. Keeps a running total of the file sizes.

```java
    public Mono<ScreenRecording> completeRecording(String projectId, String userEmail) {
        return screenRecordingRepository
                .findByRecruiterProjectIdAndUserEmailAndStatus(projectId, userEmail, "RECORDING")
                .switchIfEmpty(Mono.error(ApiException.notFound("Active recording not found")))
                .flatMap(recording -> {
                    recording.setStatus("COMPLETED");
                    recording.setCompletedAt(LocalDateTime.now());
                    if (recording.getStartedAt() != null) {
                        recording.setDurationSeconds(
                                java.time.Duration.between(recording.getStartedAt(), recording.getCompletedAt()).getSeconds()
                        );
                    }
                    return screenRecordingRepository.save(recording);
                });
    }
```
*   `completeRecording()`: Called when the candidate hits "Submit Exam". It calculates the exact `Duration` based on timestamps, marks it `COMPLETED`, and saves it so the recruiter can now view it.

```java
    public reactor.core.publisher.Flux<String> getCandidatesWithCompletedRecordings(String projectId, String recruiterId) {
        return screenRecordingRepository
                .findByRecruiterIdAndRecruiterProjectIdAndStatus(recruiterId, projectId, "COMPLETED")
                .map(ScreenRecording::getUserEmail)
                .distinct();
    }
```
*   `getCandidatesWithCompletedRecordings()`: Returns a deduplicated stream of candidate emails who have finished their exams for a specific project.

---

## 4. `TenantAdminController.java`

Handles operations for Tenant Admins managing their own recruiters and their onboarding flow.

```java
@RestController
@RequestMapping("/api/tenant-admin")
@RequiredArgsConstructor
@Slf4j
public class TenantAdminController {
    private final TenantUserRepository tenantUserRepository;
    private final RecruiterUserRepository recruiterUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final OtpService otpService;
```
*   `@RestController`: Registers this class as a Spring REST controller.
*   `@RequestMapping("/api/tenant-admin")`: Configures base path routing.
*   `tenantUserRepository`: Handles query/modification of tenant profiles.
*   `recruiterUserRepository`: Manages recruiters belonging to the organization.
*   `passwordEncoder`: Hashes password credentials before storage.
*   `jwtService` & `otpService`: Handles onboarding token verification and mail dispatch.

```java
    @GetMapping("/me")
    public Mono<ApiResponse<TenantUser>> getProfile(Authentication auth) {
        return tenantUserRepository.findById(auth.getName())
                .switchIfEmpty(Mono.error(ApiException.notFound("Tenant Admin not found")))
                .map(user -> {
                    user.setPasswordHash(null);
                    return ApiResponse.success("ok", user);
                });
    }
```
*   `getProfile()`: Retrieves profile details of the currently authenticated tenant admin.
*   `auth.getName()`: Returns the unique identifier mapped to the JWT subject.
*   `switchIfEmpty(...)`: Raises HTTP 404 if the user is missing from MongoDB.
*   `user.setPasswordHash(null)`: Strips sensitive password strings before sending to clients.

```java
    @GetMapping("/recruiters")
    public Flux<RecruiterUser> listRecruiters(Authentication auth) {
        return recruiterUserRepository.findByTenantId(auth.getName())
                .map(r -> {
                    r.setPasswordHash(null);
                    return r;
                });
    }
```
*   `listRecruiters()`: Lists all recruiters hired under this organization.
*   `findByTenantId(auth.getName())`: Filters recruiters by matching their `tenantId` to the active tenant administrator's user ID.
*   `r.setPasswordHash(null)`: Obfuscates passwords from the response list.

```java
    @PostMapping("/recruiters")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<ApiResponse<RecruiterUser>> createRecruiter(
            @RequestBody CreateRecruiterRequest req,
            Authentication auth) {
        return tenantUserRepository.findById(auth.getName())
                .switchIfEmpty(Mono.error(ApiException.unauthorized("Not a tenant admin")))
                .flatMap(tenant -> 
                        recruiterUserRepository.existsByCompanyEmail(req.companyEmail())
                                .flatMap(exists -> {
                                    if (exists) return Mono.error(ApiException.conflict("Email already registered"));
                                    RecruiterUser r = RecruiterUser.builder()
                                            .id(UUID.randomUUID().toString())
                                            .name(req.name())
                                            .companyEmail(req.companyEmail())
                                            .passwordHash(passwordEncoder.encode(req.password()))
                                            .companyName(tenant.getCompanyName())
                                            .tenantId(tenant.getId())
                                            .role(UserRole.RECRUITER)
                                            .emailVerified(true)
                                            .createdAt(LocalDateTime.now())
                                            .updatedAt(LocalDateTime.now())
                                            .build();
                                    return recruiterUserRepository.save(r);
                                })
                )
                .map(saved -> {
                    saved.setPasswordHash(null);
                    return ApiResponse.success("Recruiter created", saved);
                });
    }
```
*   `createRecruiter(...)`: Commits a new recruiter to the tenant admin's team.
*   `tenantUserRepository.findById(...)`: Verifies that the creator actually has an active tenant admin profile.
*   `existsByCompanyEmail(...)`: Confirms that the recruiter's company email is unique.
*   `passwordEncoder.encode(req.password())`: Encrypts the recruiter's initial password.
*   `tenant.getCompanyName()` and `tenant.getId()`: Copies the parent tenant's parameters to establish the entity link.
*   `role(UserRole.RECRUITER)`: Formally sets the user's role.
*   `emailVerified(true)`: Marks the account verified by default.

```java
    @DeleteMapping("/recruiters/{id}")
    public Mono<ApiResponse<Void>> deleteRecruiter(@PathVariable String id, Authentication auth) {
        return recruiterUserRepository.findById(id)
                .flatMap(r -> {
                    if (!auth.getName().equals(r.getTenantId())) {
                        return Mono.error(ApiException.forbidden("Not your recruiter"));
                    }
                    r.setActive(0);
                    r.setCompanyEmail(r.getCompanyEmail() + "_deleted_" + System.currentTimeMillis());
                    return recruiterUserRepository.save(r);
                })
                .thenReturn(ApiResponse.success("Recruiter removed", null));
    }
```
*   `deleteRecruiter(...)`: Soft-deletes a recruiter under the tenant admin's organization.
*   `!auth.getName().equals(r.getTenantId())`: **Security Guardrail.** Ensures tenant admins can only delete their own recruiters.
*   `r.setActive(0)`: Changes the active state.
*   `r.setCompanyEmail(...)`: Appends a deleted flag and timestamp to release the email string.

```java
    @PostMapping("/public/onboard")
    public Mono<ApiResponse<String>> onboard(@RequestBody OnboardRequest req) {
        if (!jwtService.isValid(req.token())) {
            return Mono.error(ApiException.badRequest("Invalid or expired token"));
        }
        
        String userId = jwtService.getUserId(req.token());
        String role = jwtService.getRole(req.token());
        
        if (!"ONBOARDING".equals(role)) {
            return Mono.error(ApiException.badRequest("Invalid token purpose"));
        }

        return tenantUserRepository.findById(userId)
                .switchIfEmpty(Mono.error(ApiException.badRequest("User not found")))
                .flatMap(user -> {
                    user.setPasswordHash(passwordEncoder.encode(req.password()));
                    user.setEmailVerified(true);
                    return tenantUserRepository.save(user);
                })
                .map(saved -> ApiResponse.success("Password set successfully. You can now login.", "ok"));
    }
}
```
*   `onboard(...)`: Public onboarding step.
*   `jwtService.isValid(req.token())`: Validates token integrity.
*   `jwtService.getUserId(...)` and `jwtService.getRole(...)`: Decodes the token subject and role constraint.
*   `"ONBOARDING".equals(role)`: **Security Guardrail.** Enforces that only token scopes intended for onboarding are accepted.
*   `user.setPasswordHash(...)`: Encrypts the user's password.
*   `user.setEmailVerified(true)`: Formally verifies the tenant's email address.
*   `tenantUserRepository.save(user)`: Saves the tenant user back to the database.

