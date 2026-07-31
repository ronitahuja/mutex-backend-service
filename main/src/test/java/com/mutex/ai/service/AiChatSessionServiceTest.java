package com.mutex.ai.service;

import com.mutex.ai.model.ChatMessage;
import com.mutex.ai.model.ChatSession;
import com.mutex.ai.repository.ChatSessionRepository;
import com.mutex.ai.service.llm.LlmApiFactory;
import com.mutex.ai.service.mcp.McpService;
import com.mutex.common.exception.ApiException;
import com.mutex.common.pagination.ReactivePageService;
import com.mutex.common.util.EncryptionUtil;
import com.mutex.storage.R2StorageService;
import com.mutex.project.model.LlmOption;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.project.service.CandidateProjectReadinessService;
import com.mutex.recruiter.service.RecruiterMcpServerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AiChatSessionServiceTest {
    private static final String PROJECT_ID = "candidate-session";
    private static final String USER_ID = "candidate@example.com";
    private static final String TENANT_ID = "tenant-1";

    private ChatSessionRepository chatSessionRepository;
    private ProjectSessionRepository projectSessionRepository;
    private ProjectRepository projectRepository;
    private CandidateProjectReadinessService candidateProjectReadinessService;
    private AiChatService service;

    @BeforeEach
    void setUp() {
        chatSessionRepository = mock(ChatSessionRepository.class);
        projectSessionRepository = mock(ProjectSessionRepository.class);
        projectRepository = mock(ProjectRepository.class);
        candidateProjectReadinessService = mock(CandidateProjectReadinessService.class);
        service = new AiChatService(
                chatSessionRepository,
                projectSessionRepository,
                projectRepository,
                mock(CodeIndexingService.class),
                candidateProjectReadinessService,
                mock(LlmApiFactory.class),
                mock(WebClient.Builder.class),
                mock(R2StorageService.class),
                mock(EncryptionUtil.class),
                mock(McpService.class),
                mock(RecruiterMcpServerService.class),
                mock(TokenQuotaService.class),
                mock(ReactivePageService.class));

        when(projectSessionRepository.findById(PROJECT_ID))
                .thenReturn(Mono.just(activeCandidateProject()));
        when(projectRepository.findByIdAndTenantId(
                "project-1",
                TENANT_ID))
                .thenReturn(Mono.just(challengeProject()));
        when(candidateProjectReadinessService.requireReady(any(Project.class)))
                .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
    }

    @Test
    void listsEveryOwnedThreadInRepositoryOrder() {
        ChatSession newest = chat("chat-2", "Newest chat", 2);
        ChatSession older = chat("chat-1", "Older chat", 4);
        when(chatSessionRepository
                .findAllByTenantIdAndProjectSessionIdAndCandidateEmail(
                TENANT_ID,
                PROJECT_ID,
                USER_ID))
                .thenReturn(Flux.just(newest, older));

        StepVerifier.create(service.listSessions(PROJECT_ID, USER_ID))
                .assertNext(summaries -> {
                    org.junit.jupiter.api.Assertions.assertEquals(
                            List.of("chat-2", "chat-1"),
                            summaries.stream().map(summary -> summary.id()).toList());
                    org.junit.jupiter.api.Assertions.assertEquals(
                            "Newest chat",
                            summaries.getFirst().title());
                    org.junit.jupiter.api.Assertions.assertEquals(
                            2,
                            summaries.getFirst().messageCount());
                })
                .verifyComplete();
    }

    @Test
    void acceptsCanonicalizableActiveStatusFromManualTestData() {
        ProjectSession project = activeCandidateProject();
        project.setStatus("active");
        when(projectSessionRepository.findById(PROJECT_ID))
                .thenReturn(Mono.just(project));
        when(chatSessionRepository
                .findAllByTenantIdAndProjectSessionIdAndCandidateEmail(
                TENANT_ID,
                PROJECT_ID,
                USER_ID))
                .thenReturn(Flux.empty());

        StepVerifier.create(service.listSessions(PROJECT_ID, USER_ID))
                .expectNext(List.of())
                .verifyComplete();
    }

    @Test
    void createsAnIndependentThreadWithTheSelectedModel() {
        when(chatSessionRepository.save(any(ChatSession.class)))
                .thenAnswer(invocation -> {
                    ChatSession session = invocation.getArgument(0);
                    session.setId("chat-new");
                    return Mono.just(session);
                });

        StepVerifier.create(service.createSession(
                        PROJECT_ID,
                        USER_ID,
                        "option-1"))
                .assertNext(session -> {
                    org.junit.jupiter.api.Assertions.assertEquals(
                            "chat-new",
                            session.getId());
                    org.junit.jupiter.api.Assertions.assertEquals(
                            "New chat",
                            session.getTitle());
                    org.junit.jupiter.api.Assertions.assertEquals(
                            "option-1",
                            session.getLlmOptionId());
                    org.junit.jupiter.api.Assertions.assertTrue(
                            session.getMessages().isEmpty());
                })
                .verifyComplete();
    }

    @Test
    void hidesThreadsThatAreNotOwnedByTheCandidate() {
        when(chatSessionRepository.findOwnedByIdAndTenantId(
                "another-users-chat",
                TENANT_ID,
                PROJECT_ID,
                USER_ID))
                .thenReturn(Mono.empty());

        StepVerifier.create(service.getSession(
                        PROJECT_ID,
                        USER_ID,
                        "another-users-chat"))
                .expectErrorMatches(error ->
                        error instanceof ApiException apiException
                                && apiException.getStatus().value() == 404)
                .verify();
    }

    private ProjectSession activeCandidateProject() {
        return ProjectSession.builder()
                .id(PROJECT_ID)
                .tenantId(TENANT_ID)
                .candidateEmail(USER_ID)
                .projectId("project-1")
                .status("ACTIVE")
                .expiresAt(LocalDateTime.now().plusHours(1))
                .build();
    }

    private Project challengeProject() {
        return Project.builder()
                .id("project-1")
                .tenantId(TENANT_ID)
                .llmOptions(List.of(LlmOption.builder()
                        .id("option-1")
                        .provider("OPENAI")
                        .model("gpt-test")
                        .build()))
                .build();
    }

    private ChatSession chat(String id, String title, int messageCount) {
        List<ChatMessage> messages = java.util.stream.IntStream
                .range(0, messageCount)
                .mapToObj(index -> ChatMessage.builder()
                        .role(index % 2 == 0 ? "user" : "assistant")
                        .content("Message " + index)
                        .build())
                .toList();
        return ChatSession.builder()
                .id(id)
                .tenantId(TENANT_ID)
                .projectSessionId(PROJECT_ID)
                .candidateEmail(USER_ID)
                .title(title)
                .messages(messages)
                .createdAt(LocalDateTime.now().minusMinutes(5))
                .updatedAt(LocalDateTime.now())
                .build();
    }
}
