package com.mutex.project.service;

import com.mutex.ai.service.CodeIndexingService;
import com.mutex.ai.service.mcp.McpService;
import com.mutex.auth.service.InvitationTokenService;
import com.mutex.auth.service.OtpService;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.model.RecruiterUser;
import com.mutex.common.exception.ApiException;
import com.mutex.common.util.EncryptionUtil;
import com.mutex.project.model.LlmOption;
import com.mutex.project.model.Project;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.recruiter.dto.CreateRecruiterProjectRequest;
import com.mutex.recruiter.repository.ProjectAccessRepository;
import com.mutex.recruiter.repository.ScreenRecordingRepository;
import com.mutex.tenant.repository.TenantSettingsRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

@ExtendWith(MockitoExtension.class)
class ProjectServiceActivationTest {

    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private ProjectAccessRepository projectAccessRepository;
    @Mock
    private ScreenRecordingRepository screenRecordingRepository;
    @Mock
    private OtpService otpService;
    @Mock
    private InvitationTokenService invitationTokenService;
    @Mock
    private EncryptionUtil encryptionUtil;
    @Mock
    private McpService mcpService;
    @Mock
    private ProjectEnvironmentService projectEnvironmentService;
    @Mock
    private CodeIndexingService codeIndexingService;
    @Mock
    private RecruiterUserRepository recruiterUserRepository;
    @Mock
    private TenantSettingsRepository tenantSettingsRepository;
    @Mock
    private CreateRecruiterProjectRequest request;

    private ProjectService projectService;

    @BeforeEach
    void setUp() {
        projectService = new ProjectService(
                projectRepository,
                projectAccessRepository,
                screenRecordingRepository,
                otpService,
                invitationTokenService,
                encryptionUtil,
                mcpService,
                projectEnvironmentService,
                codeIndexingService,
                recruiterUserRepository,
                tenantSettingsRepository);
        org.mockito.Mockito.lenient()
                .when(recruiterUserRepository.findById("recruiter-1"))
                .thenReturn(Mono.just(RecruiterUser.builder()
                        .id("recruiter-1")
                        .tenantId("tenant-1")
                        .build()));
        org.mockito.Mockito.lenient()
                .when(recruiterUserRepository.findById("recruiter-2"))
                .thenReturn(Mono.just(RecruiterUser.builder()
                        .id("recruiter-2")
                        .tenantId("tenant-1")
                        .build()));
    }

    @Test
    void newProjectCannotStartActiveBeforeIndexing() {
        when(request.status()).thenReturn("ACTIVE");

        StepVerifier.create(projectService.createProject(
                        request,
                        "recruiter-1"))
                .expectErrorMatches(error ->
                        error instanceof ApiException
                                && error.getMessage().contains(
                                        "wait for code indexing"))
                .verify();

        verify(projectRepository, never()).save(
                org.mockito.ArgumentMatchers.any(Project.class));
    }

    @Test
    void createsAnImmediatelyResumableEmptyDraft() {
        when(projectRepository.save(any(Project.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));

        StepVerifier.create(projectService.createDraft("recruiter-1"))
                .assertNext(project -> {
                    assertEquals("recruiter-1", project.getOwnerId());
                    assertEquals(
                            ProjectService.UNTITLED_CHALLENGE_NAME,
                            project.getName());
                    assertEquals("DRAFT", project.getStatus());
                    assertEquals("NONE", project.getIndexingStatus());
                    assertEquals("NONE", project.getImageStatus());
                    assertEquals(45, project.getEstimatedMinutes());
                    assertEquals(0, project.getTestCases().size());
                })
                .verifyComplete();
    }

    @Test
    void draftCannotBecomeActiveWithoutAUsableIndex() {
        Project project = draftProject();
        when(request.status()).thenReturn("ACTIVE");
        when(projectRepository.findByIdAndTenantIdAndOwnerId(
                "project-1",
                "tenant-1",
                "recruiter-1"))
                .thenReturn(Mono.just(project));
        when(codeIndexingService.requireReadyIndex(project))
                .thenReturn(Mono.error(ApiException.badRequest(
                        "A usable code index is required")));

        StepVerifier.create(projectService.updateProject(
                        "project-1",
                        request,
                        "recruiter-1"))
                .expectErrorMatches(error ->
                        error instanceof ApiException
                                && error.getMessage().contains(
                                        "usable code index"))
                .verify();

        verify(projectRepository, never()).save(project);
    }

    @Test
    void draftCanBecomeActiveAfterIndexReadinessIsVerified() {
        Project project = draftProject();
        when(request.status()).thenReturn("ACTIVE");
        when(projectRepository.findByIdAndTenantIdAndOwnerId(
                "project-1",
                "tenant-1",
                "recruiter-1"))
                .thenReturn(Mono.just(project));
        when(codeIndexingService.requireReadyIndex(project))
                .thenReturn(Mono.empty());
        when(projectRepository.save(project))
                .thenReturn(Mono.just(project));

        StepVerifier.create(projectService.updateProject(
                        "project-1",
                        request,
                        "recruiter-1"))
                .assertNext(updated -> assertEquals(
                        "ACTIVE",
                        updated.getStatus()))
                .verifyComplete();

        verify(codeIndexingService).requireReadyIndex(project);
    }

    @Test
    void llmOnlyDraftUpdateKeepsPreparedRuntimeReady() {
        Project project = draftProject();
        project.setDockerFilePath("Dockerfile");
        project.setImageStatus("READY");
        project.setCurrentImageId("image-1");
        project.setLlmOptions(List.of());
        LlmOption option = LlmOption.builder()
                .id("option-1")
                .provider("openrouter")
                .model("vendor/model")
                .capabilities(List.of("text"))
                .inputTokenLimit(131_072)
                .outputTokenLimit(16_384)
                .build();

        when(request.name()).thenReturn(project.getName());
        when(request.status()).thenReturn("DRAFT");
        when(request.projectArchiveKey())
                .thenReturn(project.getProjectArchiveKey());
        when(request.dockerFilePath()).thenReturn("Dockerfile");
        when(request.llmOptions()).thenReturn(List.of(option));
        when(projectRepository.findByIdAndTenantIdAndOwnerId(
                "project-1",
                "tenant-1",
                "recruiter-1"))
                .thenReturn(Mono.just(project));
        when(projectRepository.save(project))
                .thenReturn(Mono.just(project));

        StepVerifier.create(projectService.updateProject(
                        "project-1",
                        request,
                        "recruiter-1"))
                .assertNext(updated -> {
                    assertEquals("READY", updated.getImageStatus());
                    assertEquals("image-1", updated.getCurrentImageId());
                    assertEquals(1, updated.getLlmOptions().size());
                })
                .verifyComplete();
    }

    @Test
    void decryptsAnOwnedLlmCredentialForEditing() {
        Project project = draftProject();
        project.setLlmOptions(List.of(LlmOption.builder()
                .id("option-1")
                .encryptedApiKey("encrypted-key")
                .build()));

        when(projectRepository.findByIdAndTenantIdAndOwnerId(
                "project-1",
                "tenant-1",
                "recruiter-1"))
                .thenReturn(Mono.just(project));
        when(encryptionUtil.decrypt("encrypted-key"))
                .thenReturn("provider-key");

        StepVerifier.create(projectService.getLlmApiKey(
                        "project-1",
                        "option-1",
                        "recruiter-1"))
                .expectNext("provider-key")
                .verifyComplete();
    }

    @Test
    void rejectsCredentialReadsFromAnotherRecruiter() {
        Project project = draftProject();
        project.setLlmOptions(List.of(LlmOption.builder()
                .id("option-1")
                .encryptedApiKey("encrypted-key")
                .build()));

        when(projectRepository.findByIdAndTenantIdAndOwnerId(
                "project-1",
                "tenant-1",
                "recruiter-2"))
                .thenReturn(Mono.empty());

        StepVerifier.create(projectService.getLlmApiKey(
                        "project-1",
                        "option-1",
                        "recruiter-2"))
                .expectErrorMatches(error ->
                        error instanceof ApiException
                                && error.getMessage().contains("Project not found"))
                .verify();

        verify(encryptionUtil, never()).decrypt("encrypted-key");
    }

    private static Project draftProject() {
        return Project.builder()
                .id("project-1")
                .tenantId("tenant-1")
                .ownerId("recruiter-1")
                .name("Indexed challenge")
                .status("DRAFT")
                .projectArchiveKey("projects/project-1.zip")
                .indexingStatus("COMPLETED")
                .indexedChunkCount(3)
                .build();
    }
}
