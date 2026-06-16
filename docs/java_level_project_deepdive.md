# Java-Level Module Deep Dive: `project`

This module manages the core business entities of the platform: **Projects** (the coding templates created by Recruiters) and **Project Sessions** (the individual workspaces instantiated when a candidate takes an assessment or practice).

---

## 1. `ProjectService.java` (Recruiter Templates)

This service manages the original templates that recruiters create (e.g., "React Junior Dev Test").

```java
@Service
@RequiredArgsConstructor
public class ProjectService {
    private final ProjectRepository projectRepository;
    private final LocalStorageService localStorageService;
    private final DockerTerminalService dockerTerminalService;
    private final ProjectAccessRepository projectAccessRepository;
```
*   `ProjectRepository`: The MongoDB repository for storing the metadata of the templates.
*   `LocalStorageService`: Used to upload and read the starter `.zip` files attached to these templates.
*   `DockerTerminalService`: Injected so we can build Docker images immediately after a project template is created.

### Creating a Project Template

```java
    public Mono<ProjectResponse> createProject(ProjectRequest request, FilePart zipFile, String ownerId) {
        Project project = Project.builder()
                .ownerId(ownerId)
                .name(request.name())
                // ...
                .build();

        return projectRepository.save(project)
                .flatMap(saved -> {
                    if (zipFile != null) {
                        return localStorageService.saveProjectZip(saved.getId(), zipFile)
                                .flatMap(key -> {
                                    saved.setProjectS3Key(key);
                                    saved.setUpdatedAt(LocalDateTime.now());
                                    return projectRepository.save(saved);
                                });
                    }
                    return Mono.just(saved);
                })
```
*   First, we save the basic text metadata to MongoDB to get a unique `_id`.
*   If the recruiter uploaded a `.zip` file of starter code (`FilePart`), we stream it to the local hard drive using `localStorageService` and update the `Project` entity with the `projectS3Key` (the path to the zip).

```java
                .flatMap(saved -> {
                    String imageTag = "mutex-template-" + saved.getId();
                    saved.setDockerImage(imageTag);
                    return projectRepository.save(saved)
                            .flatMap(s -> dockerTerminalService.buildDockerImage(imageTag, s.getProjectS3Key(), request.dockerFilePath())
                                    .thenReturn(s));
                })
                .map(this::toResponse);
    }
```
*   **The Crucial Step**: After the ZIP is saved, we instruct the `DockerTerminalService` to programmatically run a Docker Build (`buildDockerImage`). This takes the uploaded ZIP, finds the `Dockerfile` inside it, and compiles it into a frozen Docker Image tagged `mutex-template-{id}`. 
*   This ensures that when 50 candidates start this assessment simultaneously, the server doesn't have to `npm install` 50 times. It just boots the pre-built image instantly!

---

## 2. `ProjectSessionService.java` (Candidate Workspaces)

When a candidate actually starts taking an assessment, they don't modify the recruiter's original `Project`. They get a clone called a `ProjectSession`.

```java
    public Mono<ProjectResponse> createProjectSession(ProjectSessionRequest request, String userId, String userRole) {
        if (request.projectId() != null && !request.projectId().isEmpty()) {
            return projectRepository.findById(request.projectId())
                    .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")))
                    .flatMap(project -> {
```
*   If the request contains a `projectId`, it means the candidate is attempting a specific Recruiter Assessment.

```java
                        ProjectSession session = ProjectSession.builder()
                                .userId(userId)
                                .userRole(userRole)
                                .projectId(project.getId())
                                .name(project.getName())
                                // Inherit the S3 key and Image from the Recruiter's template
                                .projectS3Key(project.getProjectS3Key())
                                .dockerFilePath(project.getDockerImage())
                                .build();
                        return projectSessionRepository.save(session);
                    })
```
*   We copy the `projectS3Key` and `dockerFilePath` from the parent template to the child session. When `TerminalWebSocketHandler` asks Docker to boot the container, it will boot the pre-built `mutex-template-{id}` image.

### Guarding Interview Time Limits

```java
    public Mono<ProjectResponse> getProjectSessionById(String id, String userId) {
        return projectSessionRepository.findById(id)
                .flatMap(session -> {
                    // Check if time has expired for CANDIDATES
                    if ("CANDIDATE".equals(session.getUserRole()) && "ACTIVE".equals(session.getStatus())) {
                        return projectAccessRepository.findByRecruiterProjectIdAndUserEmail(...)
                                .flatMap(access -> projectRepository.findById(session.getProjectId())
                                        .flatMap(template -> {
                                            if (access.getStartedAt() != null && template.getEstimatedMinutes() > 0) {
                                                long minutesPassed = java.time.temporal.ChronoUnit.MINUTES.between(
                                                        access.getStartedAt(), java.time.LocalDateTime.now()
                                                );
                                                if (minutesPassed >= template.getEstimatedMinutes()) {
                                                    return Mono.error(ApiException.forbidden("Interview time has expired."));
                                                }
                                            }
                                            return Mono.just(session);
                                        }))
                    }
                    return Mono.just(session);
                })
    }
```
*   **What is this?** A security checkpoint. Every time the frontend polls for session data, the backend recalculates exactly how many minutes have passed since `startedAt`. If it exceeds the recruiter's `estimatedMinutes`, the API hard-errors with a 403 Forbidden, forcefully locking the candidate out of the terminal.

### Syncing File Edits

```java
    public Mono<ProjectResponse> updateFileContent(String sessionId, String filePath, FileContentRequest request, String userId) {
        return projectSessionRepository.findById(sessionId)
                .flatMap(session -> {
                    String decodedPath = filePath.replace("%2F", "/");
                    return dockerTerminalService.updateFileInContainer(sessionId, decodedPath, request.content())
                            .thenReturn(toResponse(session));
                });
    }
```
*   If the frontend Monaco Editor detects the user changed a file, it calls this endpoint. We decode the URL-encoded file path and pass the raw string directly to `dockerTerminalService`, which uses the `docker exec` API to overwrite the file inside the running container instantly.
