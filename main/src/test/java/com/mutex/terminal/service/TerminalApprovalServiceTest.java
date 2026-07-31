package com.mutex.terminal.service;

import com.mutex.common.exception.ApiException;
import com.mutex.common.pagination.PageSpec;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.project.service.ProjectService;
import com.mutex.terminal.dto.CommandApprovalRequest;
import com.mutex.terminal.handler.TerminalWebSocketHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Sort;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TerminalApprovalServiceTest {
    @Mock
    private ProjectService projectService;
    @Mock
    private ProjectSessionRepository projectSessionRepository;
    @Mock
    private TerminalWebSocketHandler terminalWebSocketHandler;

    private TerminalApprovalService service;

    @BeforeEach
    void setUp() {
        service = new TerminalApprovalService(
                projectService,
                projectSessionRepository,
                terminalWebSocketHandler);
    }

    @Test
    void listsPendingCommandsOnlyAfterProjectOwnershipIsVerified() {
        CommandApprovalRequest request = new CommandApprovalRequest(
                "project-1",
                "session-1",
                "candidate@example.test",
                "rm -rf build",
                LocalDateTime.now());
        when(projectService.getProjectById("project-1", "recruiter-1"))
                .thenReturn(Mono.just(Project.builder().id("project-1").build()));
        when(terminalWebSocketHandler.getPendingApprovals("project-1"))
                .thenReturn(List.of(request));

        StepVerifier.create(service.getPendingApprovals(
                        "project-1",
                        "recruiter-1",
                        pageSpec()))
                .assertNext(page -> org.junit.jupiter.api.Assertions
                        .assertEquals(List.of(request), page.items()))
                .verifyComplete();
    }

    @Test
    void listsPendingCommandsAcrossRecruiterProjects() {
        LocalDateTime firstRequestedAt = LocalDateTime.now().minusSeconds(5);
        CommandApprovalRequest first = new CommandApprovalRequest(
                "project-1",
                "session-1",
                "first@example.test",
                "npm install",
                firstRequestedAt);
        CommandApprovalRequest second = new CommandApprovalRequest(
                "project-2",
                "session-2",
                "second@example.test",
                "docker ps",
                firstRequestedAt.plusSeconds(1));
        when(terminalWebSocketHandler.getAllPendingApprovals())
                .thenReturn(List.of(first, second));
        when(projectService.getProjectById("project-1", "recruiter-1"))
                .thenReturn(Mono.just(Project.builder().id("project-1").build()));
        when(projectService.getProjectById("project-2", "recruiter-1"))
                .thenReturn(Mono.just(Project.builder().id("project-2").build()));

        StepVerifier.create(service.getAllPendingApprovals(
                        "recruiter-1",
                        pageSpec()))
                .assertNext(page -> org.junit.jupiter.api.Assertions
                        .assertEquals(List.of(first, second), page.items()))
                .verifyComplete();
    }

    @Test
    void rejectsApprovalFromARecruiterWhoDoesNotOwnTheProject() {
        ProjectSession session = ProjectSession.builder()
                .id("session-1")
                .projectId("project-1")
                .build();
        when(projectSessionRepository.findById("session-1"))
                .thenReturn(Mono.just(session));
        when(projectService.getProjectById("project-1", "other-recruiter"))
                .thenReturn(Mono.error(ApiException.forbidden("Access denied")));

        StepVerifier.create(service.respondToApproval(
                        "session-1",
                        true,
                        "other-recruiter"))
                .expectErrorMatches(error -> error instanceof ApiException
                        && ((ApiException) error).getStatus().value() == 403)
                .verify();

        verify(terminalWebSocketHandler, never())
                .respondToCommand("session-1", true);
    }

    @Test
    void appliesOneDecisionToAnOwnedPendingCommand() {
        ProjectSession session = ProjectSession.builder()
                .id("session-1")
                .projectId("project-1")
                .build();
        when(projectSessionRepository.findById("session-1"))
                .thenReturn(Mono.just(session));
        when(projectService.getProjectById("project-1", "recruiter-1"))
                .thenReturn(Mono.just(Project.builder().id("project-1").build()));
        when(terminalWebSocketHandler.respondToCommand("session-1", false))
                .thenReturn(true);

        StepVerifier.create(service.respondToApproval(
                        "session-1",
                        false,
                        "recruiter-1"))
                .verifyComplete();

        verify(terminalWebSocketHandler).respondToCommand("session-1", false);
    }

    private static PageSpec pageSpec() {
        return PageSpec.of(
                0,
                50,
                "",
                "requestedAt",
                "asc",
                Map.of("requestedAt", "requestedAt"),
                "requestedAt",
                Sort.Direction.ASC);
    }
}
