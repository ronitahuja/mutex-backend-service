package com.mutex.project.service;

import com.mutex.auth.service.OtpService;
import com.mutex.common.exception.ApiException;
import com.mutex.common.util.EncryptionUtil;
import com.mutex.project.model.Project;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.recruiter.dto.CreateRecruiterProjectRequest;
import com.mutex.recruiter.dto.LLMSettingsRequest;
import com.mutex.recruiter.dto.RecordingChunkRequest;
import com.mutex.recruiter.dto.ShareProjectRequest;
import com.mutex.recruiter.model.ProjectAccess;
import com.mutex.recruiter.model.ScreenRecording;
import com.mutex.recruiter.model.UserLLMSettings;
import com.mutex.recruiter.repository.ProjectAccessRepository;
import com.mutex.recruiter.repository.ScreenRecordingRepository;
import com.mutex.recruiter.repository.UserLLMSettingsRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class ProjectService {
    private final ProjectRepository projectRepository;
    private final ProjectAccessRepository projectAccessRepository;
    private final UserLLMSettingsRepository userLLMSettingsRepository;
    private final ScreenRecordingRepository screenRecordingRepository;
    private final OtpService otpService;
    private final EncryptionUtil encryptionUtil;

    // ─── MASTER PROJECT CRUD ───────────────────────────────────────────────

    public Mono<Project> createProject(CreateRecruiterProjectRequest request, boolean isPublic, String ownerId) {
        Project project = Project.builder()
                .isPublic(isPublic)
                .ownerId(ownerId)
                .name(request.name())
                .description(request.description())
                .readme(request.readme())
                .difficulty(request.difficulty() != null ? request.difficulty() : "MEDIUM")
                .tags(request.tags() != null ? request.tags() : new ArrayList<>())
                .language(request.language() != null ? request.language() : "javascript")
                .category(request.category() != null ? request.category() : "fullstack")
                .s3Key(request.s3Key())
                .estimatedMinutes(request.estimatedMinutes())
                .dockerImage(request.dockerImage() != null ? request.dockerImage() : "node:20-alpine")
                .startCommand(request.startCommand())
                .testCases(request.testCases())
                .status("ACTIVE")
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
        return projectRepository.save(project);
    }

    public Mono<Project> saveProject(Project project) {
        return projectRepository.save(project);
    }

    public Flux<Project> getProjects(boolean isPublic, String ownerId) {
        if (isPublic) {
            return projectRepository.findByIsPublicTrueAndStatus("ACTIVE")
                    .sort((a, b) -> Integer.compare(a.getOrder(), b.getOrder()));
        } else {
            return projectRepository.findByOwnerId(ownerId);
        }
    }

    public Flux<Project> getAdminTemplates() {
        return projectRepository.findByIsPublicTrueAndStatus("ACTIVE")
                .sort((a, b) -> Integer.compare(a.getOrder(), b.getOrder()));
    }

    public Flux<Project> getAdminTemplatesIncludingInactive() {
        return projectRepository.findAll()
                .filter(Project::isPublic)
                .sort((a, b) -> Integer.compare(a.getOrder(), b.getOrder()));
    }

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

    public Mono<Project> getPublicProjectById(String projectId) {
        return projectRepository.findById(projectId)
                .filter(Project::isPublic)
                .switchIfEmpty(Mono.error(ApiException.notFound("Public Template not found")));
    }

    public Mono<Project> updateProject(String projectId, CreateRecruiterProjectRequest request, boolean isPublic, String ownerId) {
        return getProjectById(projectId, isPublic, ownerId)
                .flatMap(project -> {
                    project.setName(request.name());
                    if (request.description() != null) project.setDescription(request.description());
                    if (request.readme() != null) project.setReadme(request.readme());
                    if (request.difficulty() != null) project.setDifficulty(request.difficulty());
                    if (request.tags() != null) project.setTags(request.tags());
                    if (request.language() != null) project.setLanguage(request.language());
                    if (request.category() != null) project.setCategory(request.category());
                    if (request.s3Key() != null && !request.s3Key().isEmpty()) project.setS3Key(request.s3Key());
                    if (request.estimatedMinutes() > 0) project.setEstimatedMinutes(request.estimatedMinutes());
                    if (request.dockerImage() != null) project.setDockerImage(request.dockerImage());
                    if (request.startCommand() != null) project.setStartCommand(request.startCommand());
                    if (request.testCases() != null) project.setTestCases(request.testCases());
                    project.setUpdatedAt(LocalDateTime.now());
                    return projectRepository.save(project);
                });
    }

    public Mono<Void> deleteProject(String projectId, boolean isPublic, String ownerId) {
        return getProjectById(projectId, isPublic, ownerId)
                .flatMap(project -> {
                    if (isPublic) {
                        return projectRepository.deleteById(projectId);
                    } else {
                        return projectAccessRepository.deleteByRecruiterProjectId(projectId)
                                .then(screenRecordingRepository.deleteByRecruiterProjectId(projectId))
                                .then(userLLMSettingsRepository.deleteByRecruiterProjectId(projectId))
                                .then(projectRepository.deleteById(projectId));
                    }
                });
    }

    // ─── CANDIDATE SHARING / ACCESS LOGIC (Recruiter specific) ────────────

    public Mono<Void> shareProject(String projectId, ShareProjectRequest request, String recruiterId) {
        return getProjectById(projectId, false, recruiterId)
                .flatMap(project -> {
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
                                                                .active(true)
                                                                .grantedAt(LocalDateTime.now())
                                                                .build();
                                                        return projectAccessRepository.save(access);
                                                    }))
                                                    .flatMap(access -> {
                                                        access.setActive(true);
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

    public Mono<Void> revokeAccess(String projectId, String email, String recruiterId) {
        return getProjectById(projectId, false, recruiterId)
                .then(projectAccessRepository.findByRecruiterProjectIdAndUserEmail(projectId, email))
                .switchIfEmpty(Mono.error(ApiException.notFound("Access not found")))
                .flatMap(access -> {
                    access.setActive(false);
                    return projectAccessRepository.save(access);
                })
                .then();
    }

    public Flux<ProjectAccess> getProjectUsers(String projectId, String recruiterId) {
        return getProjectById(projectId, false, recruiterId)
                .thenMany(projectAccessRepository.findByRecruiterProjectId(projectId));
    }

    // ─── LLM SETTINGS & SCREEN RECORDING ────────────────────────────────

    public Mono<UserLLMSettings> getLLMSettings(String projectId, String email, String recruiterId) {
        return getProjectById(projectId, false, recruiterId)
                .then(userLLMSettingsRepository.findByRecruiterProjectIdAndUserEmail(projectId, email))
                .switchIfEmpty(Mono.error(ApiException.notFound("LLM settings not found")));
    }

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

    public Mono<ScreenRecording> getRecordingInfo(String projectId, String email, String recruiterId) {
        return getProjectById(projectId, false, recruiterId)
                .then(screenRecordingRepository.findByRecruiterProjectIdAndUserEmailAndStatus(
                        projectId, email, "COMPLETED"))
                .switchIfEmpty(Mono.error(ApiException.notFound("Recording not found")));
    }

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
                    keys.add(request.chunkKey());
                    recording.setS3ChunkKeys(keys);
                    recording.setTotalSizeBytes(recording.getTotalSizeBytes() + request.chunkSizeBytes());
                    return screenRecordingRepository.save(recording);
                })
                .map(recording -> Map.of("recordingId", recording.getId(), "status", "saved"));
    }
}
