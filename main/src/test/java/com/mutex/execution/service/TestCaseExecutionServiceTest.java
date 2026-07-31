package com.mutex.execution.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mutex.common.exception.ApiException;
import com.mutex.execution.model.TestCase;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.project.service.CandidateProjectReadinessService;
import com.mutex.terminal.model.TerminalSession;
import com.mutex.terminal.repository.TerminalSessionRepository;
import com.mutex.terminal.service.DockerTerminalService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TestCaseExecutionServiceTest {
    @Mock
    private ProjectSessionRepository projectSessionRepository;
    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private TerminalSessionRepository terminalSessionRepository;
    @Mock
    private DockerTerminalService dockerTerminalService;
    @Mock
    private CandidateProjectReadinessService candidateProjectReadinessService;

    private ObjectMapper objectMapper;
    private TestCaseExecutionService testCaseExecutionService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        testCaseExecutionService = new TestCaseExecutionService(
                projectSessionRepository,
                projectRepository,
                terminalSessionRepository,
                dockerTerminalService,
                objectMapper,
                candidateProjectReadinessService);
    }

    @Test
    void executesCandidateTestsInsideExistingEditedWorkspace() {
        TestCase testCase = TestCase.builder()
                .id("test-1")
                .name("Edited code")
                .type("command")
                .command("node solution.js")
                .expectedBodyContains("candidate edit")
                .isPublic(true)
                .build();
        @SuppressWarnings("unchecked")
        Map<String, Object> serialized =
                objectMapper.convertValue(testCase, Map.class);
        ProjectSession projectSession = ProjectSession.builder()
                .id("session-1")
                .projectId("project-1")
                .candidateEmail("candidate@example.com")
                .status("ACTIVE")
                .expiresAt(LocalDateTime.now().plusMinutes(30))
                .build();
        Project project = Project.builder()
                .id("project-1")
                .testCases(Map.of("test-1", serialized))
                .build();
        TerminalSession terminalSession = TerminalSession.builder()
                .id("terminal-1")
                .projectSessionId("session-1")
                .candidateEmail("candidate@example.com")
                .containerId("candidate-container")
                .status("RUNNING")
                .expiresAt(projectSession.getExpiresAt())
                .build();

        when(projectSessionRepository.findById("session-1"))
                .thenReturn(Mono.just(projectSession));
        when(projectRepository.findById("project-1"))
                .thenReturn(Mono.just(project));
        when(candidateProjectReadinessService.requireReady(project))
                .thenReturn(Mono.just(project));
        when(terminalSessionRepository
                .findFirstByProjectSessionIdAndStatusOrderByCreatedAtDesc("session-1", "RUNNING"))
                .thenReturn(Mono.just(terminalSession));
        when(dockerTerminalService.execCommand(
                "candidate-container",
                "node solution.js"))
                .thenReturn(Mono.just("candidate edit"));

        StepVerifier.create(testCaseExecutionService.executeTests(
                        "session-1",
                        "candidate@example.com"))
                .assertNext(result -> {
                    assertEquals(1, result.getPassedTests());
                    assertEquals(0, result.getFailedTests());
                })
                .verifyComplete();

        verify(dockerTerminalService)
                .execCommand("candidate-container", "node solution.js");
        verify(dockerTerminalService, never()).stopContainer(anyString());
        verify(dockerTerminalService, never()).removeContainer(anyString());
    }

    @Test
    void rejectsAnotherCandidateBeforeContainerLookup() {
        ProjectSession projectSession = ProjectSession.builder()
                .id("session-1")
                .projectId("project-1")
                .candidateEmail("owner@example.com")
                .status("ACTIVE")
                .expiresAt(LocalDateTime.now().plusMinutes(30))
                .build();
        when(projectSessionRepository.findById("session-1"))
                .thenReturn(Mono.just(projectSession));

        StepVerifier.create(testCaseExecutionService.executeTests(
                        "session-1",
                        "intruder@example.com"))
                .expectError(ApiException.class)
                .verify();

        verify(terminalSessionRepository, never())
                .findFirstByProjectSessionIdAndStatusOrderByCreatedAtDesc(anyString(), anyString());
    }
}
