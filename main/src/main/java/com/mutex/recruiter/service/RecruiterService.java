package com.mutex.recruiter.service;

import com.mutex.auth.service.OtpService;
import com.mutex.common.exception.ApiException;
import com.mutex.common.util.EncryptionUtil;
import com.mutex.project.model.ProjectFile;
import com.mutex.recruiter.dto.*;
import com.mutex.recruiter.model.*;
import com.mutex.recruiter.repository.*;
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
public class RecruiterService {
    private final RecruiterProjectRepository recruiterProjectRepository;
    private final ProjectAccessRepository projectAccessRepository;
    private final UserLLMSettingsRepository userLLMSettingsRepository;
    private final ScreenRecordingRepository screenRecordingRepository;
    private final OtpService otpService;
    private final EncryptionUtil encryptionUtil;

    public Mono<RecruiterProject> saveProject(RecruiterProject project) {
        return recruiterProjectRepository.save(project);
    }

    public Mono<RecruiterProject> createProject(CreateRecruiterProjectRequest request, String recruiterId) {
        RecruiterProject project = RecruiterProject.builder()
            .recruiterId(recruiterId)
            .name(request.name())
            .description(request.description())
            .templateId(request.templateId())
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
            .status("DRAFT")
            .createdAt(LocalDateTime.now())
            .updatedAt(LocalDateTime.now())
            .build();
        return recruiterProjectRepository.save(project);
    }

    public Flux<RecruiterProject> getRecruiterProjects(String recruiterId) {
        return recruiterProjectRepository.findByRecruiterId(recruiterId);
    }

    public Mono<RecruiterProject> getProjectById(String projectId, String recruiterId) {
        return recruiterProjectRepository.findById(projectId)
            .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")))
            .flatMap(project -> {
                if (!project.getRecruiterId().equals(recruiterId)) {
                    return Mono.error(ApiException.forbidden("Access denied to this project"));
                }
                return Mono.just(project);
            });
    }

    public Mono<RecruiterProject> updateProject(String projectId, CreateRecruiterProjectRequest request,
                                                  String recruiterId) {
        return getProjectById(projectId, recruiterId)
            .flatMap(project -> {
                project.setName(request.name());
                if (request.description() != null) project.setDescription(request.description());
                if (request.readme() != null) project.setReadme(request.readme());
                if (request.difficulty() != null) project.setDifficulty(request.difficulty());
                if (request.tags() != null) project.setTags(request.tags());
                if (request.language() != null) project.setLanguage(request.language());
                if (request.category() != null) project.setCategory(request.category());
                if (request.s3Key() != null) project.setS3Key(request.s3Key());
                if (request.estimatedMinutes() > 0) project.setEstimatedMinutes(request.estimatedMinutes());
                if (request.dockerImage() != null) project.setDockerImage(request.dockerImage());
                if (request.startCommand() != null) project.setStartCommand(request.startCommand());
                if (request.testCases() != null) project.setTestCases(request.testCases());
                project.setUpdatedAt(LocalDateTime.now());
                return recruiterProjectRepository.save(project);
            });
    }

    public Mono<Void> shareProject(String projectId, ShareProjectRequest request, String recruiterId) {
        return getProjectById(projectId, recruiterId)
            .flatMap(project -> {
                // Activate project
                project.setStatus("ACTIVE");
                return recruiterProjectRepository.save(project)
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
                                    return projectAccessRepository.save(access);
                                })
                                .then(otpService.sendOtp(email, "project-access:" + projectId))
                        )
                    )
                    .then();
            });
    }

    public Mono<Void> revokeAccess(String projectId, String email, String recruiterId) {
        return getProjectById(projectId, recruiterId)
            .then(projectAccessRepository.findByRecruiterProjectIdAndUserEmail(projectId, email))
            .switchIfEmpty(Mono.error(ApiException.notFound("Access not found")))
            .flatMap(access -> {
                access.setActive(false);
                return projectAccessRepository.save(access);
            })
            .then();
    }

    public Flux<ProjectAccess> getProjectUsers(String projectId, String recruiterId) {
        return getProjectById(projectId, recruiterId)
            .thenMany(projectAccessRepository.findByRecruiterProjectId(projectId));
    }

    public Mono<UserLLMSettings> getLLMSettings(String projectId, String email, String recruiterId) {
        return getProjectById(projectId, recruiterId)
            .then(userLLMSettingsRepository.findByRecruiterProjectIdAndUserEmail(projectId, email))
            .switchIfEmpty(Mono.error(ApiException.notFound("LLM settings not found")));
    }

    public Mono<UserLLMSettings> saveLLMSettings(String projectId, String email,
                                                   LLMSettingsRequest request, String recruiterId) {
        return getProjectById(projectId, recruiterId)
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
        return getProjectById(projectId, recruiterId)
            .then(screenRecordingRepository.findByRecruiterProjectIdAndUserEmailAndStatus(
                projectId, email, "COMPLETED"))
            .switchIfEmpty(Mono.error(ApiException.notFound("Recording not found")));
    }

    public Mono<Map<String, Object>> saveRecordingChunk(String projectId, RecordingChunkRequest request, String recruiterId) {
        return getProjectById(projectId, recruiterId)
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
            .map(recording -> Map.<String, Object>of("recordingId", recording.getId(), "status", "saved"));
    }

    /**
     * Cascade-deletes a recruiter project and ALL associated data:
     * - ProjectAccess records (candidate invitation links are invalidated)
     * - ScreenRecording records
     * - UserLLMSettings records
     * - The RecruiterProject document itself
     */
    public Mono<Void> deleteProject(String projectId, String recruiterId) {
        return getProjectById(projectId, recruiterId)
            .flatMap(project ->
                projectAccessRepository.deleteByRecruiterProjectId(projectId)
                    .then(screenRecordingRepository.deleteByRecruiterProjectId(projectId))
                    .then(userLLMSettingsRepository.deleteByRecruiterProjectId(projectId))
                    .then(recruiterProjectRepository.deleteById(projectId))
            );
    }
}
