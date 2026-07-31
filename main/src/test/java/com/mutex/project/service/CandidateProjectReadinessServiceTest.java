package com.mutex.project.service;

import com.mutex.ai.service.CodeIndexingService;
import com.mutex.common.exception.ApiException;
import com.mutex.project.model.Project;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CandidateProjectReadinessServiceTest {
    @Mock
    private CodeIndexingService codeIndexingService;

    private CandidateProjectReadinessService service;

    @BeforeEach
    void setUp() {
        service = new CandidateProjectReadinessService(codeIndexingService);
    }

    @Test
    void permitsCandidateOnlyWhenTheActualIndexIsUsable() {
        Project project = Project.builder().id("project-1").build();
        when(codeIndexingService.hasReadyIndex(project)).thenReturn(Mono.just(true));

        StepVerifier.create(service.requireReady(project))
                .expectNext(project)
                .verifyComplete();

        verify(codeIndexingService).hasReadyIndex(project);
    }

    @Test
    void returnsCandidateSafeConflictWhenIndexIsMissing() {
        Project project = Project.builder().id("project-1").build();
        when(codeIndexingService.hasReadyIndex(project)).thenReturn(Mono.just(false));

        StepVerifier.create(service.requireReady(project))
                .expectErrorSatisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertEquals(HttpStatus.CONFLICT, exception.getStatus());
                    assertEquals(
                            CandidateProjectReadinessService.ERROR_CODE,
                            exception.getCode());
                    assertEquals(
                            CandidateProjectReadinessService.ERROR_MESSAGE,
                            exception.getMessage());
                })
                .verify();
    }

    @Test
    void hidesIndexInfrastructureFailuresFromCandidate() {
        Project project = Project.builder().id("project-1").build();
        when(codeIndexingService.hasReadyIndex(project))
                .thenReturn(Mono.error(new IllegalStateException("redis unavailable")));

        StepVerifier.create(service.requireReady(project))
                .expectErrorSatisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertEquals(HttpStatus.SERVICE_UNAVAILABLE, exception.getStatus());
                    assertEquals(
                            CandidateProjectReadinessService.ERROR_CODE,
                            exception.getCode());
                    assertEquals(
                            CandidateProjectReadinessService.ERROR_MESSAGE,
                            exception.getMessage());
                })
                .verify();
    }
}
