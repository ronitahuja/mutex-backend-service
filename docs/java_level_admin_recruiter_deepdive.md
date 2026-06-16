# Java-Level Module Deep Dive: `admin` & `recruiter`

The **Admin** and **Recruiter** modules are the primary user-facing REST APIs for the people managing the platform. Unlike `terminal` or `ai` which contain heavy programmatic logic, these modules are standard Spring WebFlux CRUD (Create, Read, Update, Delete) layers.

---

## 1. The `admin` Module

The admin module is restricted. According to `SecurityConfig.java`, any request hitting `/api/admin/**` requires the `ROLE_ADMIN` authority in the JWT.

### `AdminController.java`
This controller gives super-users ultimate control over the platform's data.

```java
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {
    private final RecruiterUserRepository recruiterUserRepository;
    private final ProjectService projectService;
```

#### Banning/Removing Users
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
*   **The Soft Delete**: We never actually call `.deleteById()` on the MongoDB repository. Deleting rows permanently destroys historical data.
*   Instead, we use `doOnNext()` to mutate the object:
    1.  `setActive(0)`: The global flag that hides them from all future database queries.
    2.  `setCompanyEmail(...)`: Because the `companyEmail` column in MongoDB is marked with `@Indexed(unique = true)`, we append `_deleted_1718524900` to the string. This instantly frees up the original email so the recruiter could theoretically sign up again in the future without triggering a `DuplicateKeyException` from the database.

---

## 2. The `recruiter` Module

This module serves the Recruiter Dashboard. It allows companies to invite candidates, configure the AI strictness, and review candidate screen recordings.

### `RecruiterController.java`
```java
    @PostMapping("/projects/{projectId}/invite")
    public Mono<ApiResponse<Void>> inviteCandidate(
            @PathVariable String projectId,
            @RequestBody Map<String, String> body,
            Authentication auth) {
```
*   `Authentication auth`: Spring Security injects this. It mathematically guarantees that the user hitting this endpoint is the recruiter logged in, preventing recruiters from sending invites on behalf of other companies.

```java
        return projectRepository.findById(projectId)
                // ... validation ...
                .flatMap(project -> projectAccessRepository.findByRecruiterProjectIdAndUserEmail(projectId, email)
                        .flatMap(existing -> {
                            if (existing.getActive() != 1) {
                                existing.setActive(1);
                                existing.setUpdatedAt(LocalDateTime.now());
                                return projectAccessRepository.save(existing);
                            }
                            return Mono.just(existing);
                        })
                        .switchIfEmpty(Mono.defer(() -> {
                            ProjectAccess access = ProjectAccess.builder()
                                    .recruiterId(auth.getName())
                                    .recruiterProjectId(projectId)
                                    .userEmail(email)
                                    // ...
                                    .build();
                            return projectAccessRepository.save(access);
                        }))
```
*   **Upsert Logic**: When a recruiter invites an email, we check if `ProjectAccess` already exists. If it exists but was soft-deleted (`active = 0`), we restore it (`active = 1`). If it doesn't exist, we use `switchIfEmpty(Mono.defer())` to lazily construct a brand new `ProjectAccess` document and save it.

```java
                .flatMap(saved -> otpService.sendProjectInvitation(email, projectId, projectName))
```
*   Finally, we trigger the `OtpService` which delegates the actual SMTP email sending to a background thread (`Schedulers.boundedElastic()`), ensuring the Recruiter's dashboard button doesn't freeze while the email is sending.

### `ScreenRecordingService.java`
This service handles the WebM video blobs sent by the frontend during proctored exams.

```java
    public Mono<Void> saveChunkMetadata(String projectId, String userEmail, String recordingS3Key, long chunkSizeBytes) {
        return projectRepository.findById(projectId)
                .flatMap(project -> {
                    return screenRecordingRepository.findByRecruiterProjectIdAndUserEmailAndStatus(projectId, userEmail, "RECORDING")
                            // ... creates if missing ...
                            .flatMap(recording -> {
                                List<String> keys = recording.getS3ChunkKeys();
                                if (!keys.contains(recordingS3Key)) {
                                    keys.add(recordingS3Key);
                                }
                                recording.setTotalSizeBytes(recording.getTotalSizeBytes() + chunkSizeBytes);
                                return screenRecordingRepository.save(recording);
                            });
                }).then();
    }
```
*   **The Chunking Problem**: Browsers cannot send a 2-hour video file in one HTTP request if it crashes. They send the video in 5-second "chunks".
*   This logic finds the ongoing `ScreenRecording` document in MongoDB and appends the newly uploaded chunk's `recordingS3Key` to an array list, while keeping a running tally of the `totalSizeBytes`.

```java
    public Mono<ScreenRecording> completeRecording(String projectId, String userEmail) {
        return screenRecordingRepository.findByRecruiterProjectIdAndUserEmailAndStatus(projectId, userEmail, "RECORDING")
                .flatMap(recording -> {
                    recording.setStatus("COMPLETED");
                    recording.setCompletedAt(LocalDateTime.now());
                    recording.setDurationSeconds(Duration.between(recording.getStartedAt(), recording.getCompletedAt()).getSeconds());
                    return screenRecordingRepository.save(recording);
                });
    }
```
*   When the candidate hits "Submit Exam", this calculates the exact mathematical `Duration` of the video and marks the status as `COMPLETED`, allowing the Recruiter to now view the stitched-together video on their dashboard.
