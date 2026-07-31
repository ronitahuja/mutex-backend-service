package com.mutex.project.controller;

import com.mutex.auth.security.CandidateRequestScope;
import com.mutex.storage.R2StorageService;
import com.mutex.execution.model.ExecutionResult;
import com.mutex.execution.service.TestCaseExecutionService;
import com.mutex.project.dto.ProjectResponse;
import com.mutex.project.service.ProjectSessionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProjectControllerSubmissionTest {

    @Mock
    private ProjectSessionService projectSessionService;
    @Mock
    private R2StorageService r2StorageService;
    @Mock
    private TestCaseExecutionService testCaseExecutionService;
    @Mock
    private Authentication authentication;

    @InjectMocks
    private ProjectController projectController;

    @BeforeEach
    void setUpCandidateScope() {
        doReturn(List.of(new SimpleGrantedAuthority(
                "ROLE_CANDIDATE")))
                .when(authentication)
                .getAuthorities();
        when(authentication.getDetails())
                .thenReturn(new CandidateRequestScope(
                        "candidate@example.com",
                        "tenant-1",
                        "project-1",
                        "access-1"));
    }

    @Test
    void submissionRunsTestsThenRecordsResultWithoutEndingSession() {
        ExecutionResult executionResult = ExecutionResult.builder()
                .projectId("session-1")
                .userId("candidate@example.com")
                .results(List.of())
                .totalTests(3)
                .passedTests(2)
                .build();
        ProjectResponse activeSession = sessionResponse("ACTIVE", null);

        when(testCaseExecutionService.executeTests(
                "session-1",
                "candidate@example.com",
                "tenant-1"))
                .thenReturn(Mono.just(executionResult));
        when(projectSessionService.submitProjectSession(
                "session-1",
                "candidate@example.com",
                "project-1",
                "access-1",
                "tenant-1",
                executionResult))
                .thenReturn(Mono.just(activeSession));

        StepVerifier.create(projectController.submitProject(
                        "session-1",
                        authentication))
                .assertNext(response -> assertEquals(
                        executionResult,
                        response.getData()))
                .verifyComplete();

        InOrder order = inOrder(
                testCaseExecutionService,
                projectSessionService);
        order.verify(testCaseExecutionService).executeTests(
                "session-1",
                "candidate@example.com",
                "tenant-1");
        order.verify(projectSessionService).submitProjectSession(
                "session-1",
                "candidate@example.com",
                "project-1",
                "access-1",
                "tenant-1",
                executionResult);
    }

    @Test
    void timerTimeoutDelegatesToIdempotentAutoSubmission() {
        LocalDateTime submittedAt = LocalDateTime.now();
        ProjectResponse submittedSession = sessionResponse("SUBMITTED", submittedAt);

        when(projectSessionService.completeTimedOutSession(
                "session-1",
                "candidate@example.com",
                "project-1",
                "access-1",
                "tenant-1"))
                .thenReturn(Mono.just(submittedSession));

        StepVerifier.create(projectController.completeTimedOutProject(
                        "session-1",
                        authentication))
                .assertNext(response -> {
                    assertEquals(submittedSession, response.getData());
                    assertEquals(
                            "Interview ended and submitted automatically",
                            response.getMessage());
                })
                .verifyComplete();
    }

    private static ProjectResponse sessionResponse(
            String status,
            LocalDateTime submittedAt) {
        return new ProjectResponse(
                "session-1",
                "candidate@example.com",
                "CANDIDATE",
                "project-1",
                "Challenge",
                "Description",
                null,
                "Dockerfile",
                status,
                0,
                LocalDateTime.now(),
                LocalDateTime.now(),
                submittedAt,
                LocalDateTime.now().plusMinutes(30),
                1800,
                null);
    }
}
