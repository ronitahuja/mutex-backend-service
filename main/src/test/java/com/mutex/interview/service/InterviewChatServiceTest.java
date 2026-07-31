package com.mutex.interview.service;

import com.mutex.common.exception.ApiException;
import com.mutex.common.pagination.ReactivePageService;
import com.mutex.interview.model.InterviewChat;
import com.mutex.interview.repository.InterviewChatRepository;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.recruiter.repository.ProjectAccessRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.time.Instant;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InterviewChatServiceTest {
    @Mock
    private InterviewChatRepository chatRepository;
    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private ProjectSessionRepository projectSessionRepository;
    @Mock
    private ProjectAccessRepository projectAccessRepository;
    @Mock
    private ReactiveMongoTemplate mongoTemplate;

    private InterviewChatService service;

    @BeforeEach
    void setUp() {
        service = new InterviewChatService(
                chatRepository,
                projectRepository,
                projectSessionRepository,
                projectAccessRepository,
                org.mockito.Mockito.mock(ReactivePageService.class),
                mongoTemplate);
    }

    @Test
    void recruiterNotificationsUseOneBoundedOwnershipAggregation() {
        InterviewChat message = InterviewChat.builder()
                .id("message-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.test")
                .sender(InterviewChat.Sender.CANDIDATE)
                .message("Please review")
                .timestamp(Instant.now())
                .build();
        when(mongoTemplate.aggregate(
                any(org.springframework.data.mongodb.core.aggregation
                        .Aggregation.class),
                eq("interview_chats"),
                eq(InterviewChat.class)))
                .thenReturn(Flux.just(message));

        StepVerifier.create(service.getRecruiterNotifications(
                        "recruiter@example.test",
                        "tenant-1",
                        Instant.EPOCH))
                .expectNext(message)
                .verifyComplete();
    }

    @Test
    void candidateSenderAndEmailAreDerivedFromAuthentication() {
        ProjectSession session = ProjectSession.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.test")
                .status("ACTIVE")
                .expiresAt(LocalDateTime.now().plusMinutes(10))
                .build();
        InterviewChat request = InterviewChat.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.test")
                .sender(InterviewChat.Sender.RECRUITER)
                .message("  Please help  ")
                .build();
        when(projectSessionRepository
                .findFirstByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByCreatedAtDesc(
                        "tenant-1",
                        "project-1",
                        "candidate@example.test",
                        1))
                .thenReturn(Mono.just(session));
        when(chatRepository.save(any(InterviewChat.class)))
                .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        StepVerifier.create(service.saveMessage(
                        request,
                        "candidate@example.test",
                        false,
                        "tenant-1"))
                .assertNext(saved -> {
                    assertEquals(
                            InterviewChat.Sender.CANDIDATE,
                            saved.getSender());
                    assertEquals("candidate@example.test", saved.getCandidateEmail());
                    assertEquals("Please help", saved.getMessage());
                })
                .verifyComplete();

        verify(chatRepository).save(any(InterviewChat.class));
    }

    @Test
    void candidateChatAcceptsCanonicalizableActiveStatus() {
        ProjectSession session = ProjectSession.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.test")
                .status("active")
                .expiresAt(LocalDateTime.now().plusMinutes(10))
                .build();
        InterviewChat request = InterviewChat.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.test")
                .message("Hello")
                .build();
        when(projectSessionRepository
                .findFirstByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByCreatedAtDesc(
                        "tenant-1",
                        "project-1",
                        "candidate@example.test",
                        1))
                .thenReturn(Mono.just(session));
        when(chatRepository.save(any(InterviewChat.class)))
                .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        StepVerifier.create(service.saveMessage(
                        request,
                        "candidate@example.test",
                        false,
                        "tenant-1"))
                .expectNextCount(1)
                .verifyComplete();
    }

    @Test
    void recruiterMustOwnProjectAndCandidateAccess() {
        InterviewChat request = InterviewChat.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.test")
                .message("Hello")
                .build();
        when(projectRepository.findByIdAndTenantIdAndOwnerId(
                "project-1",
                "tenant-1",
                "recruiter@example.test"))
                .thenReturn(Mono.just(Project.builder().id("project-1").build()));
        when(projectAccessRepository.existsByTenantIdAndProjectIdAndCandidateEmail(
                "tenant-1",
                "project-1",
                "candidate@example.test"))
                .thenReturn(Mono.just(false));

        StepVerifier.create(service.saveMessage(
                        request,
                        "recruiter@example.test",
                        true,
                        "tenant-1"))
                .expectErrorMatches(error -> error instanceof ApiException
                        && ((ApiException) error).getStatus().value() == 404)
                .verify();
    }

    @Test
    void expiredCandidateCannotPostChatMessages() {
        ProjectSession session = ProjectSession.builder()
                .projectId("project-1")
                .candidateEmail("candidate@example.test")
                .status("ACTIVE")
                .expiresAt(LocalDateTime.now().minusSeconds(1))
                .build();
        when(projectSessionRepository
                .findFirstByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByCreatedAtDesc(
                        "tenant-1",
                        "project-1",
                        "candidate@example.test",
                        1))
                .thenReturn(Mono.just(session));

        StepVerifier.create(service.saveMessage(
                        InterviewChat.builder()
                                .projectId("project-1")
                                .candidateEmail("candidate@example.test")
                                .message("Hello")
                                .build(),
                        "candidate@example.test",
                        false,
                        "tenant-1"))
                .expectErrorMatches(error -> error instanceof ApiException
                        && ((ApiException) error).getStatus().value() == 403)
                .verify();
    }
}
