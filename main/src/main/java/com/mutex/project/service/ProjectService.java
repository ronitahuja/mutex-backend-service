package com.mutex.project.service;

import com.mutex.ai.service.CodeIndexingService;
import com.mutex.auth.service.OtpService;
import com.mutex.auth.service.InvitationTokenService;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.common.exception.ApiException;
import com.mutex.common.util.EncryptionUtil;
import com.mutex.project.model.Project;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.recruiter.dto.CreateRecruiterProjectRequest;
import com.mutex.recruiter.dto.ShareProjectRequest;
import com.mutex.recruiter.model.InvitationDeliveryStatus;
import com.mutex.recruiter.model.ProjectAccess;
import com.mutex.recruiter.repository.ProjectAccessRepository;
import com.mutex.recruiter.repository.ScreenRecordingRepository;
import com.mutex.tenant.model.TenantSettings;
import com.mutex.tenant.repository.TenantSettingsRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;

@Service
@RequiredArgsConstructor
public class ProjectService {
    static final int MAX_SYSTEM_PROMPT_LENGTH = 8_000;
    public static final String UNTITLED_CHALLENGE_NAME =
            "Untitled Challenge";

    private static final long PENDING_INVITATION_RETRY_MINUTES = 5;

    private final ProjectRepository projectRepository;
    private final ProjectAccessRepository projectAccessRepository;
    private final ScreenRecordingRepository screenRecordingRepository;
    private final OtpService otpService;
    private final InvitationTokenService invitationTokenService;
    private final EncryptionUtil encryptionUtil;
    private final com.mutex.ai.service.mcp.McpService mcpService;
    private final ProjectEnvironmentService projectEnvironmentService;
    private final CodeIndexingService codeIndexingService;
    private final RecruiterUserRepository recruiterUserRepository;
    private final TenantSettingsRepository tenantSettingsRepository;

    // ─── MASTER PROJECT CRUD ───────────────────────────────────────────────

    public Mono<Project> createDraft(String ownerId) {
        return createDraft(ownerId, null);
    }

    public Mono<Project> createDraft(
            String ownerId,
            String requestTenantId) {
        return requireRecruiterTenantId(ownerId, requestTenantId)
                .flatMap(tenantId -> projectRepository.save(
                        Project.builder()
                                .tenantId(tenantId)
                                .ownerId(ownerId)
                                .name(UNTITLED_CHALLENGE_NAME)
                                .description("")
                                .readme("")
                                .difficulty("MEDIUM")
                                .tags(new ArrayList<>())
                                .languages(new ArrayList<>())
                                .category("backend")
                                .estimatedMinutes(45)
                                .dockerFilePath("Dockerfile")
                                .testCases(new java.util.LinkedHashMap<>())
                                .llmOptions(new ArrayList<>())
                                .encryptedEnvironmentFile(null)
                                .environmentRevision(null)
                                .environmentConfigured(false)
                                .indexingStatus("NONE")
                                .indexedChunkCount(0)
                                .imageStatus("NONE")
                                .status("DRAFT")
                                .createdAt(LocalDateTime.now())
                                .updatedAt(LocalDateTime.now())
                                .build()));
    }

    public Mono<Project> createProject(CreateRecruiterProjectRequest request, String ownerId) {
        return createProject(request, ownerId, null);
    }

    public Mono<Project> createProject(
            CreateRecruiterProjectRequest request,
            String ownerId,
            String requestTenantId) {
        if ("ACTIVE".equals(request.status())) {
            return Mono.error(ApiException.badRequest(
                    "Create the challenge as a draft, upload its source, "
                            + "and wait for code indexing before activation"));
        }
        return requireRecruiterTenantId(ownerId, requestTenantId)
                .flatMap(tenantId -> {
                    Project project = Project.builder()
                            .tenantId(tenantId)
                            .ownerId(ownerId)
                            .name(request.name())
                            .description(request.description())
                            .readme(request.readme())
                            .difficulty(request.difficulty() != null ? request.difficulty() : "MEDIUM")
                            .tags(request.tags() != null ? request.tags() : new ArrayList<>())
                            .languages(request.languages() != null ? request.languages() : new ArrayList<>())
                            .category(request.category() != null ? request.category() : "fullstack")
                            .projectArchiveKey(request.projectArchiveKey())
                            .estimatedMinutes(request.estimatedMinutes())
                            .dockerFilePath(request.dockerFilePath() != null ? request.dockerFilePath() : "Dockerfile")
                            .testCases(request.testCases())
                            .llmOptions(secureLlmOptionCredentials(
                                    null,
                                    validateAndNormalizeLlmOptions(
                                            null,
                                            request.llmOptions()),
                                    encryptionUtil::encrypt))
                            .encryptedEnvironmentFile(null)
                            .environmentRevision(null)
                            .environmentConfigured(false)
                            .indexingStatus("NONE")
                            .indexedChunkCount(0)
                            .imageStatus("NONE")
                            .status(normalizeProjectStatus(request.status(), "DRAFT"))
                            .createdAt(LocalDateTime.now())
                            .updatedAt(LocalDateTime.now())
                            .build();
                    applyEnvironmentUpdate(
                            project,
                            request.environmentFile());
                    return projectRepository.save(project);
                });
    }

    public Mono<Project> saveProject(Project project) {
        if (project.getTenantId() == null
                || project.getTenantId().isBlank()) {
            return Mono.error(ApiException.forbidden(
                    "Tenant scope is required to save this project"));
        }
        return projectRepository.save(project);
    }

    public Flux<Project> getProjects(String ownerId) {
        return getProjects(ownerId, null);
    }

    public Flux<Project> getProjects(
            String ownerId,
            String requestTenantId) {
        return requireRecruiterTenantId(ownerId, requestTenantId)
                .flatMapMany(tenantId ->
                        projectRepository.findByTenantIdAndOwnerId(
                                tenantId,
                                ownerId));
    }

    public Mono<Project> getProjectById(String projectId, String ownerId) {
        return getProjectById(projectId, ownerId, null);
    }

    public Mono<Project> getProjectById(
            String projectId,
            String ownerId,
            String requestTenantId) {
        return requireRecruiterTenantId(ownerId, requestTenantId)
                .flatMap(tenantId -> projectRepository
                        .findByIdAndTenantIdAndOwnerId(
                                projectId,
                                tenantId,
                                ownerId))
                .switchIfEmpty(Mono.error(ApiException.notFound(
                        "Project not found")));
    }

    private Mono<String> requireRecruiterTenantId(String recruiterId) {
        return requireRecruiterTenantId(recruiterId, null);
    }

    private Mono<String> requireRecruiterTenantId(
            String recruiterId,
            String requestTenantId) {
        return (requestTenantId == null || requestTenantId.isBlank()
                ? recruiterUserRepository.findById(recruiterId)
                : recruiterUserRepository.findByIdAndTenantId(
                        recruiterId,
                        requestTenantId))
                .map(recruiter -> recruiter.getTenantId())
                .filter(tenantId -> tenantId != null
                        && !tenantId.isBlank())
                .switchIfEmpty(Mono.error(ApiException.forbidden(
                        "Recruiter tenant scope is unavailable")));
    }

    public Mono<String> getLlmApiKey(
            String projectId,
            String optionId,
            String ownerId) {
        return getLlmApiKey(projectId, optionId, ownerId, null);
    }

    public Mono<String> getLlmApiKey(
            String projectId,
            String optionId,
            String ownerId,
            String requestTenantId) {
        return getProjectById(projectId, ownerId, requestTenantId)
                .flatMap(project -> {
                    com.mutex.project.model.LlmOption option =
                            project.getLlmOptions() == null
                                    ? null
                                    : project.getLlmOptions().stream()
                                            .filter(candidate ->
                                                    Objects.equals(
                                                            candidate.getId(),
                                                            optionId))
                                            .findFirst()
                                            .orElse(null);
                    if (option == null) {
                        return Mono.error(ApiException.notFound(
                                "AI model configuration not found"));
                    }
                    if (option.getEncryptedApiKey() == null
                            || option.getEncryptedApiKey().isBlank()) {
                        return Mono.error(ApiException.notFound(
                                "No API key is configured for this AI model"));
                    }
                    try {
                        return Mono.just(encryptionUtil.decrypt(
                                option.getEncryptedApiKey()));
                    } catch (RuntimeException exception) {
                        return Mono.error(ApiException.internalError(
                                "The saved API key could not be loaded"));
                    }
                });
    }

    public Mono<Project> updateProject(String projectId, CreateRecruiterProjectRequest request, String ownerId) {
        return updateProject(projectId, request, ownerId, null);
    }

    public Mono<Project> updateProject(
            String projectId,
            CreateRecruiterProjectRequest request,
            String ownerId,
            String requestTenantId) {
        return getProjectById(projectId, ownerId, requestTenantId)
                .flatMap(project -> {
                    boolean archiveChanged =
                            request.projectArchiveKey() != null
                                    && !request.projectArchiveKey().isBlank()
                                    && !request.projectArchiveKey().equals(
                                            project.getProjectArchiveKey());
                    boolean dockerFilePathChanged =
                            request.dockerFilePath() != null
                                    && !Objects.equals(
                                            request.dockerFilePath(),
                                            project.getDockerFilePath());
                    boolean activationRequested =
                            "ACTIVE".equals(request.status())
                                    && !"ACTIVE".equals(project.getStatus());
                    Mono<Void> activationReadiness =
                            activationRequested && archiveChanged
                                    ? Mono.error(ApiException.badRequest(
                                            "Wait for the updated source archive "
                                                    + "to finish indexing before activation"))
                                    : activationRequested
                                            ? codeIndexingService
                                                    .requireReadyIndex(project)
                                            : Mono.empty();
                    return activationReadiness.then(Mono.defer(() -> {
                        project.setName(request.name());
                        if (request.description() != null) {
                            project.setDescription(request.description());
                        }
                        if (request.readme() != null) {
                            project.setReadme(request.readme());
                        }
                        if (request.difficulty() != null) {
                            project.setDifficulty(request.difficulty());
                        }
                        if (request.tags() != null) {
                            project.setTags(request.tags());
                        }
                        if (request.languages() != null) {
                            project.setLanguages(request.languages());
                        }
                        if (request.category() != null) {
                            project.setCategory(request.category());
                        }
                        if (request.projectArchiveKey() != null
                                && !request.projectArchiveKey().isEmpty()) {
                            project.setProjectArchiveKey(
                                    request.projectArchiveKey());
                        }
                        if (request.estimatedMinutes() > 0) {
                            project.setEstimatedMinutes(
                                    request.estimatedMinutes());
                        }
                        if (request.dockerFilePath() != null) {
                            project.setDockerFilePath(
                                    request.dockerFilePath());
                        }
                        if (request.testCases() != null) {
                            project.setTestCases(request.testCases());
                        }
                        boolean environmentChanged = applyEnvironmentUpdate(
                                project,
                                request.environmentFile());
                        project.setStatus(normalizeProjectStatus(
                                request.status(),
                                project.getStatus()));
                        if (request.llmOptions() != null) {
                            project.setLlmOptions(
                                    secureLlmOptionCredentials(
                                            project.getLlmOptions(),
                                            validateAndNormalizeLlmOptions(
                                                    project.getLlmOptions(),
                                                    request.llmOptions()),
                                            encryptionUtil::encrypt));
                        }
                        if (hasArchive(project.getProjectArchiveKey())
                                && (archiveChanged
                                        || dockerFilePathChanged
                                        || environmentChanged)) {
                            project.setImageStatus("NONE");
                        }
                        if (archiveChanged) {
                            project.setIndexingStatus("NONE");
                            project.setIndexedChunkCount(0);
                        }
                        project.setUpdatedAt(LocalDateTime.now());
                        return projectRepository.save(project);
                    }));
                });
    }

    static String normalizeProjectStatus(String requestedStatus, String fallback) {
        if ("ACTIVE".equals(requestedStatus) || "DRAFT".equals(requestedStatus)) {
            return requestedStatus;
        }
        return fallback == null || fallback.isBlank() ? "DRAFT" : fallback;
    }

    private static boolean hasArchive(String projectArchiveKey) {
        return projectArchiveKey != null && !projectArchiveKey.isBlank();
    }

    private boolean applyEnvironmentUpdate(Project project, String environmentFile) {
        if (environmentFile == null) {
            return false;
        }
        ProjectEnvironmentService.SecuredEnvironment securedEnvironment =
                projectEnvironmentService.secure(environmentFile);
        boolean changed = !Objects.equals(
                project.getEnvironmentRevision(),
                securedEnvironment.revision());
        project.setEncryptedEnvironmentFile(
                securedEnvironment.encryptedEnvironmentFile());
        project.setEnvironmentRevision(securedEnvironment.revision());
        project.setEnvironmentConfigured(securedEnvironment.configured());
        return changed;
    }

    static List<com.mutex.project.model.LlmOption> secureLlmOptionCredentials(
            List<com.mutex.project.model.LlmOption> existingOptions,
            List<com.mutex.project.model.LlmOption> requestedOptions,
            UnaryOperator<String> encryptor) {
        if (requestedOptions == null) {
            return null;
        }

        List<com.mutex.project.model.LlmOption> safeExisting =
                existingOptions != null ? existingOptions : List.of();
        Map<String, com.mutex.project.model.LlmOption> existingById = safeExisting.stream()
                .filter(option -> option.getId() != null)
                .collect(java.util.stream.Collectors.toMap(
                        com.mutex.project.model.LlmOption::getId,
                        option -> option,
                        (first, ignored) -> first));

        requestedOptions.forEach(option -> {
            com.mutex.project.model.LlmOption existing = existingById.get(option.getId());
            if ((option.getApiKey() == null || option.getApiKey().isBlank())
                    && existing != null) {
                if (existing.getEncryptedApiKey() != null
                        && !existing.getEncryptedApiKey().isBlank()) {
                    option.setEncryptedApiKey(existing.getEncryptedApiKey());
                }
            }
            if ((option.getMcpConfig() == null || option.getMcpConfig().isBlank())
                    && existing != null) {
                if (existing.getEncryptedMcpConfig() != null
                        && !existing.getEncryptedMcpConfig().isBlank()) {
                    option.setEncryptedMcpConfig(existing.getEncryptedMcpConfig());
                }
            }

            if (option.getApiKey() != null && !option.getApiKey().isBlank()) {
                option.setEncryptedApiKey(encryptor.apply(option.getApiKey()));
                option.setApiKey(null);
            }
            if (option.getMcpConfig() != null && !option.getMcpConfig().isBlank()) {
                option.setEncryptedMcpConfig(encryptor.apply(option.getMcpConfig()));
                option.setMcpConfig(null);
            }
        });
        return requestedOptions;
    }

    private List<com.mutex.project.model.LlmOption> validateAndNormalizeLlmOptions(
            List<com.mutex.project.model.LlmOption> existingOptions,
            List<com.mutex.project.model.LlmOption> options) {
        if (options == null) {
            return null;
        }
        options.forEach(option -> {
            option.setCapabilities(normalizeExclusiveCapabilities(option.getCapabilities()));
            option.setSystemPrompt(normalizeSystemPrompt(
                    option.getSystemPrompt()));

            if (option.getInputTokenLimit() == null) {
                option.setInputTokenLimit(131_072);
            } else if (option.getInputTokenLimit() <= 0) {
                throw ApiException.badRequest("AI input-token limit must be greater than zero.");
            }
            if (option.getOutputTokenLimit() == null
                    || option.getOutputTokenLimit() <= 0) {
                throw ApiException.badRequest("AI output-token limit must be greater than zero.");
            }

            boolean hasRequestedMcp = option.getMcpConfig() != null
                    && !option.getMcpConfig().isBlank();
            boolean hasRequestedMcpServer = option.getMcpServerId() != null
                    && !option.getMcpServerId().isBlank();
            if (hasRequestedMcp) {
                mcpService.validateConfig(option.getMcpConfig());
            }
            if (option.getCapabilities().contains("action")) {
                boolean hasExistingMcp = existingOptions != null
                        && option.getId() != null
                        && existingOptions.stream()
                                .filter(existing -> option.getId().equals(existing.getId()))
                                .anyMatch(existing ->
                                        (existing.getEncryptedMcpConfig() != null
                                                && !existing.getEncryptedMcpConfig().isBlank())
                                        || (existing.getMcpConfig() != null
                                                && !existing.getMcpConfig().isBlank()));
                if (!hasRequestedMcpServer
                        && !hasRequestedMcp
                        && !hasExistingMcp) {
                    throw ApiException.badRequest(
                            "A registered MCP server is required for an Action Model.");
                }
                if (option.getAllowedTools() == null || option.getAllowedTools().isEmpty()) {
                    throw ApiException.badRequest(
                            "Select at least one MCP tool for an Action Model.");
                }
            }
        });
        return options;
    }

    static String normalizeSystemPrompt(String systemPrompt) {
        if (systemPrompt == null || systemPrompt.isBlank()) {
            return null;
        }
        String normalized = systemPrompt.trim();
        if (normalized.length() > MAX_SYSTEM_PROMPT_LENGTH) {
            throw ApiException.badRequest(
                    "AI system prompt must be 8,000 characters or fewer.");
        }
        return normalized;
    }

    static List<String> normalizeExclusiveCapabilities(List<String> capabilities) {
        if (capabilities == null || capabilities.isEmpty()) {
            return List.of("text");
        }
        boolean hasUnsupportedCapability = capabilities.stream()
                .anyMatch(capability -> !List.of("text", "action").contains(capability));
        if (hasUnsupportedCapability) {
            throw ApiException.badRequest("Unsupported AI capability.");
        }
        return capabilities.contains("action")
                ? List.of("action")
                : List.of("text");
    }

    public Mono<Void> deleteProject(String projectId, String ownerId) {
        return deleteProject(projectId, ownerId, null);
    }

    public Mono<Void> deleteProject(
            String projectId,
            String ownerId,
            String requestTenantId) {
        return getProjectById(projectId, ownerId, requestTenantId)
                .flatMap(project -> {
                    project.setActive(0);
                    return projectRepository.save(project)
                            .then(projectAccessRepository
                                    .findByTenantIdAndProjectId(
                                            project.getTenantId(),
                                            projectId)
                                    .doOnNext(a -> a.setActive(0))
                                    .flatMap(projectAccessRepository::save)
                                    .then())
                            .then(screenRecordingRepository
                                    .findByTenantIdAndProjectId(
                                            project.getTenantId(),
                                            projectId)
                                    .doOnNext(s -> s.setActive(0))
                                    .flatMap(screenRecordingRepository::save)
                                    .then());
                });
    }

    // ─── CANDIDATE SHARING / ACCESS LOGIC (Recruiter specific) ────────────

    public Flux<ProjectAccess> shareProject(
            String projectId,
            ShareProjectRequest request,
            String recruiterId) {
        return shareProject(
                projectId,
                request,
                recruiterId,
                null);
    }

    public Flux<ProjectAccess> shareProject(
            String projectId,
            ShareProjectRequest request,
            String recruiterId,
            String requestTenantId) {
        return getProjectById(
                        projectId,
                        recruiterId,
                        requestTenantId)
                .flatMapMany(project -> {
                    return codeIndexingService.requireReadyIndex(project)
                            .then(Mono.defer(() -> {
                                if (hasArchive(project.getProjectArchiveKey())
                                        && (!"READY".equals(project.getImageStatus())
                                        || project.getCurrentImageId() == null
                                        || project.getCurrentImageId().isBlank())) {
                                    return Mono.error(ApiException.badRequest(
                                            "The project runtime is not ready. Save or retry project preparation before inviting candidates."));
                                }
                                return Mono.just(project);
                            }))
                            .flatMapMany(readyProject -> {
                                List<String> candidateEmails = request.emails().stream()
                                        .map(ProjectService::normalizeCandidateEmail)
                                        .distinct()
                                        .toList();
                                readyProject.setStatus("ACTIVE");
                                return projectRepository.save(readyProject)
                                        .thenMany(Flux.fromIterable(candidateEmails)
                                                .concatMap(email -> inviteCandidate(
                                                        readyProject,
                                                        email)));
                            });
                });
    }

    public Mono<Void> revokeAccess(String projectId, String email, String recruiterId) {
        return revokeAccess(projectId, email, recruiterId, null);
    }

    public Mono<Void> revokeAccess(
            String projectId,
            String email,
            String recruiterId,
            String requestTenantId) {
        String normalizedEmail = normalizeCandidateEmail(email);
        return getProjectById(projectId, recruiterId, requestTenantId)
                .flatMapMany(project -> projectAccessRepository
                        .findAllByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                                project.getTenantId(),
                                projectId,
                                normalizedEmail,
                                1))
                .switchIfEmpty(Flux.error(ApiException.notFound("Access not found")))
                .concatMap(access -> {
                    access.setActive(0);
                    return projectAccessRepository.save(access);
                })
                .then();
    }

    public Flux<ProjectAccess> getProjectUsers(String projectId, String recruiterId) {
        return getProjectUsers(projectId, recruiterId, null);
    }

    public Flux<ProjectAccess> getProjectUsers(
            String projectId,
            String recruiterId,
            String requestTenantId) {
        return getProjectById(projectId, recruiterId, requestTenantId)
                .flatMapMany(project -> projectAccessRepository
                        .findByTenantIdAndProjectId(
                                project.getTenantId(),
                                projectId))
                .distinct(access -> normalizeCandidateEmail(access.getCandidateEmail()));
    }

    public Mono<ProjectAccess> getProjectUser(
            String projectId,
            String candidateEmail,
            String recruiterId) {
        return getProjectUser(
                projectId,
                candidateEmail,
                recruiterId,
                null);
    }

    public Mono<ProjectAccess> getProjectUser(
            String projectId,
            String candidateEmail,
            String recruiterId,
            String requestTenantId) {
        String normalizedEmail = normalizeCandidateEmail(candidateEmail);
        return getProjectById(projectId, recruiterId, requestTenantId)
                .flatMap(project -> projectAccessRepository
                        .findAllByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                                project.getTenantId(),
                                projectId,
                                normalizedEmail,
                                1)
                        .next())
                .switchIfEmpty(Mono.error(ApiException.notFound(
                        "Candidate access not found")));
    }

    private Mono<ProjectAccess> inviteCandidate(Project project, String email) {
        return projectAccessRepository
                .findAllByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
                        project.getTenantId(),
                        project.getId(),
                        email,
                        1)
                .next()
                .flatMap(access -> {
                    if (access.isOtpVerified() || access.getStartedAt() != null) {
                        return Mono.error(ApiException.conflict(
                                "This candidate has already started or completed this challenge."));
                    }
                    if (!shouldAttemptInvitationDelivery(access)) {
                        if (access.getInvitationStatus()
                                != InvitationDeliveryStatus.PENDING) {
                            return Mono.error(ApiException.conflict(
                                    "This candidate has already been invited."));
                        }
                        return Mono.just(access);
                    }
                    return deliverInvitation(project, access);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    LocalDateTime now = LocalDateTime.now();
                    ProjectAccess access = ProjectAccess.builder()
                            .tenantId(project.getTenantId())
                            .projectId(project.getId())
                            .candidateEmail(email)
                            .otpVerified(false)
                            .active(1)
                            .grantedAt(now)
                            .invitationStatus(InvitationDeliveryStatus.PENDING)
                            .build();
                    return projectAccessRepository.save(access)
                            .flatMap(saved -> deliverInvitation(project, saved));
                }));
    }

    private boolean shouldAttemptInvitationDelivery(ProjectAccess access) {
        if (access.isOtpVerified() || access.getStartedAt() != null) {
            return false;
        }
        if (access.getInvitationStatus() == null
                || access.getInvitationStatus() == InvitationDeliveryStatus.INVITED) {
            return access.getInvitationTokenHash() == null
                    || access.getInvitationTokenHash().isBlank();
        }
        if (access.getInvitationStatus() == InvitationDeliveryStatus.DELIVERY_FAILED) {
            return true;
        }
        return access.getInvitationLastAttemptedAt() != null
                && access.getInvitationLastAttemptedAt().isBefore(
                        LocalDateTime.now().minusMinutes(PENDING_INVITATION_RETRY_MINUTES));
    }

    private Mono<ProjectAccess> deliverInvitation(Project project, ProjectAccess access) {
        if (project.getTenantId() == null
                || !project.getTenantId().equals(access.getTenantId())) {
            return Mono.error(ApiException.forbidden(
                    "Candidate access does not belong to this tenant"));
        }
        String invitationToken = invitationTokenService.generateToken();
        access.setInvitationStatus(InvitationDeliveryStatus.PENDING);
        access.setInvitationLastAttemptedAt(LocalDateTime.now());
        access.setInvitationSentAt(null);
        access.setInvitationTokenHash(invitationTokenService.hashToken(invitationToken));

        return requireTenantSettings(project)
                .flatMap(tenantSettings -> projectAccessRepository.save(access)
                .flatMap(savedAccess -> otpService.sendProjectInvitation(
                                savedAccess.getCandidateEmail(),
                                invitationToken,
                                project.getName(),
                                tenantSettings)
                        .onErrorResume(deliveryError -> {
                            savedAccess.setInvitationStatus(InvitationDeliveryStatus.DELIVERY_FAILED);
                            return projectAccessRepository.save(savedAccess)
                                    .then(Mono.error(ApiException.badGateway(
                                            "The invitation could not be delivered. Please try again.")));
                        })
                        .then(Mono.defer(() -> {
                            savedAccess.setInvitationStatus(InvitationDeliveryStatus.INVITED);
                            savedAccess.setInvitationSentAt(LocalDateTime.now());
                            return projectAccessRepository.save(savedAccess);
                        }))));
    }

    private Mono<TenantSettings> requireTenantSettings(Project project) {
        return recruiterUserRepository.findByIdAndTenantId(
                        project.getOwnerId(),
                        project.getTenantId())
                .switchIfEmpty(Mono.error(ApiException.conflict(
                        "Challenge owner is unavailable")))
                .flatMap(recruiter -> tenantSettingsRepository
                        .findById(recruiter.getTenantId()))
                .filter(settings -> settings.getSubdomain() != null
                        && !settings.getSubdomain().isBlank())
                .switchIfEmpty(Mono.error(ApiException.conflict(
                        "Configure the tenant subdomain before inviting candidates")));
    }

    private static String normalizeCandidateEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

}
