package com.mutex.terminal.service;

import com.mutex.auth.service.JwtService;
import com.mutex.auth.model.RecruiterUser;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.service.CandidateProjectReadinessService;
import com.mutex.project.service.ProjectService;
import com.mutex.recruiter.model.ProjectAccess;
import com.mutex.recruiter.repository.ProjectAccessRepository;
import com.mutex.tenant.model.TenantSettings;
import com.mutex.tenant.service.TenantAccessService;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import com.mutex.common.exception.ApiException;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ScreenStreamAuthorizationServiceTest {
    @Mock
    private JwtService jwtService;
    @Mock
    private ProjectService projectService;
    @Mock
    private ProjectAccessRepository projectAccessRepository;
    @Mock
    private ProjectSessionRepository projectSessionRepository;
    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private CandidateProjectReadinessService candidateProjectReadinessService;
    @Mock
    private RecruiterUserRepository recruiterUserRepository;
    @Mock
    private TenantAccessService tenantAccessService;
    @Mock
    private Claims claims;

    private ScreenStreamAuthorizationService service;

    @BeforeEach
    void setUp() {
        service = new ScreenStreamAuthorizationService(
                jwtService,
                projectService,
                projectAccessRepository,
                projectSessionRepository,
                projectRepository,
                candidateProjectReadinessService,
                recruiterUserRepository,
                tenantAccessService);
        lenient().when(claims.get("tenantId", String.class))
                .thenReturn("tenant-1");
        lenient().when(claims.get("projectId", String.class))
                .thenReturn("project-1");
        lenient().when(claims.get("projectAccessId", String.class))
                .thenReturn("access-1");
        lenient().when(claims.getSubject())
                .thenReturn("candidate@example.test");
        lenient().when(tenantAccessService.requireActiveSettings(
                        "tenant-1"))
                .thenReturn(Mono.just(TenantSettings.builder()
                        .id("tenant-1")
                        .tenantActive(true)
                        .build()));
        lenient().when(projectRepository.findByIdAndTenantId(
                        any(String.class),
                        org.mockito.ArgumentMatchers.eq("tenant-1")))
                .thenAnswer(invocation -> Mono.just(Project.builder()
                        .id(invocation.getArgument(0))
                        .build()));
        lenient().when(candidateProjectReadinessService.requireReady(any(Project.class)))
                .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
    }

    @Test
    void authorizesCandidateSenderForMatchingActiveVerifiedSession() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(1);
        when(jwtService.parseToken("candidate-token")).thenReturn(claims);
        when(claims.get("role", String.class)).thenReturn("CANDIDATE");
        when(claims.get("email", String.class))
                .thenReturn("candidate@example.test");
        when(projectAccessRepository.findByIdAndTenantId(
                "access-1",
                "tenant-1"))
                .thenReturn(Mono.just(ProjectAccess.builder()
                        .id("access-1")
                        .projectId("project-1")
                        .candidateEmail("candidate@example.test")
                        .otpVerified(true)
                        .startedAt(startedAt)
                        .build()));
        when(projectSessionRepository
                .findFirstByTenantIdAndProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
                        "tenant-1",
                        "project-1",
                        "candidate@example.test",
                        startedAt,
                        1))
                .thenReturn(Mono.just(ProjectSession.builder()
                        .status("ACTIVE")
                        .expiresAt(LocalDateTime.now().plusMinutes(20))
                        .build()));

        StepVerifier.create(service.authorize(
                        "project-1",
                        "Candidate@Example.Test",
                        "sender",
                        "candidate-token"))
                .verifyComplete();
    }

    @Test
    void authorizesCandidateSenderForCanonicalizableActiveStatus() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(1);
        when(jwtService.parseToken("candidate-token")).thenReturn(claims);
        when(claims.get("role", String.class)).thenReturn("CANDIDATE");
        when(claims.get("email", String.class))
                .thenReturn("candidate@example.test");
        when(projectAccessRepository.findByIdAndTenantId(
                "access-1",
                "tenant-1"))
                .thenReturn(Mono.just(ProjectAccess.builder()
                        .id("access-1")
                        .projectId("project-1")
                        .candidateEmail("candidate@example.test")
                        .otpVerified(true)
                        .startedAt(startedAt)
                        .build()));
        when(projectSessionRepository
                .findFirstByTenantIdAndProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
                        "tenant-1",
                        "project-1",
                        "candidate@example.test",
                        startedAt,
                        1))
                .thenReturn(Mono.just(ProjectSession.builder()
                        .status("active")
                        .expiresAt(LocalDateTime.now().plusMinutes(20))
                        .build()));

        StepVerifier.create(service.authorize(
                        "project-1",
                        "Candidate@Example.Test",
                        "sender",
                        "candidate-token"))
                .verifyComplete();
    }

    @Test
    void keepsCandidateScreenStreamAuthorizedWhileSubmissionResultsAreVisible() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(1);
        when(jwtService.parseToken("candidate-token")).thenReturn(claims);
        when(claims.get("role", String.class)).thenReturn("CANDIDATE");
        when(claims.get("email", String.class))
                .thenReturn("candidate@example.test");
        when(projectAccessRepository.findByIdAndTenantId(
                "access-1",
                "tenant-1"))
                .thenReturn(Mono.just(ProjectAccess.builder()
                        .id("access-1")
                        .projectId("project-1")
                        .candidateEmail("candidate@example.test")
                        .otpVerified(true)
                        .startedAt(startedAt)
                        .build()));
        when(projectSessionRepository
                .findFirstByTenantIdAndProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
                        "tenant-1",
                        "project-1",
                        "candidate@example.test",
                        startedAt,
                        1))
                .thenReturn(Mono.just(ProjectSession.builder()
                        .status("SUBMITTED")
                        .expiresAt(LocalDateTime.now().plusMinutes(20))
                        .build()));

        StepVerifier.create(service.authorize(
                        "project-1",
                        "candidate@example.test",
                        "sender",
                        "candidate-token"))
                .verifyComplete();
    }

    @Test
    void neverReactivatesAnExpiredSessionWithAFutureDeadline() {
        LocalDateTime startedAt = LocalDateTime.now().minusMinutes(1);
        ProjectSession session = ProjectSession.builder()
                .status("EXPIRED")
                .expiresAt(LocalDateTime.now().plusMinutes(20))
                .build();
        when(jwtService.parseToken("candidate-token")).thenReturn(claims);
        when(claims.get("role", String.class)).thenReturn("CANDIDATE");
        when(claims.get("email", String.class))
                .thenReturn("candidate@example.test");
        when(projectAccessRepository.findByIdAndTenantId(
                "access-1",
                "tenant-1"))
                .thenReturn(Mono.just(ProjectAccess.builder()
                        .id("access-1")
                        .projectId("project-1")
                        .candidateEmail("candidate@example.test")
                        .otpVerified(true)
                        .startedAt(startedAt)
                        .build()));
        when(projectSessionRepository
                .findFirstByTenantIdAndProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
                        "tenant-1",
                        "project-1",
                        "candidate@example.test",
                        startedAt,
                        1))
                .thenReturn(Mono.just(session));

        StepVerifier.create(service.authorize(
                        "project-1",
                        "candidate@example.test",
                        "sender",
                        "candidate-token"))
                .expectError(ApiException.class)
                .verify();

        assertEquals("EXPIRED", session.getStatus());
        verify(projectSessionRepository, never()).save(session);
    }

    @Test
    void rejectsCandidateSenderWhenTokenEmailDoesNotMatchChannel() {
        when(jwtService.parseToken("candidate-token")).thenReturn(claims);
        when(claims.get("role", String.class)).thenReturn("CANDIDATE");
        when(claims.get("email", String.class))
                .thenReturn("other@example.test");

        StepVerifier.create(service.authorize(
                        "project-1",
                        "candidate@example.test",
                        "sender",
                        "candidate-token"))
                .expectError()
                .verify();

        verify(projectAccessRepository, never())
                .findByIdAndTenantId(
                        any(String.class),
                        any(String.class));
    }

    @Test
    void rejectsCandidateSenderWhenTenantIsInactive() {
        when(jwtService.parseToken("candidate-token")).thenReturn(claims);
        when(claims.get("role", String.class)).thenReturn("CANDIDATE");
        when(claims.get("email", String.class))
                .thenReturn("candidate@example.test");
        when(tenantAccessService.requireActiveSettings("tenant-1"))
                .thenReturn(Mono.error(
                        TenantAccessService.inactiveTenant()));

        StepVerifier.create(service.authorize(
                        "project-1",
                        "candidate@example.test",
                        "sender",
                        "candidate-token"))
                .expectErrorSatisfies(error -> assertEquals(
                        TenantAccessService.INACTIVE_CODE,
                        ((ApiException) error).getCode()))
                .verify();

        verify(projectAccessRepository, never())
                .findByIdAndTenantId(
                        any(String.class),
                        any(String.class));
    }

    @Test
    void authorizesReceiverOnlyThroughRecruiterProjectOwnership() {
        when(jwtService.parseToken("recruiter-token")).thenReturn(claims);
        when(claims.get("role", String.class)).thenReturn("RECRUITER");
        when(claims.getSubject()).thenReturn("recruiter-1");
        when(recruiterUserRepository.findByIdAndTenantId(
                "recruiter-1",
                "tenant-1"))
                .thenReturn(Mono.just(RecruiterUser.builder()
                        .id("recruiter-1")
                        .tenantId("tenant-1")
                        .emailVerified(true)
                        .build()));
        when(projectService.getProjectById("project-1", "recruiter-1"))
                .thenReturn(Mono.just(Project.builder().id("project-1").build()));

        StepVerifier.create(service.authorize(
                        "project-1",
                        "candidate@example.test",
                        "receiver",
                        "recruiter-token"))
                .verifyComplete();
    }

    @Test
    void rejectsReceiverWhenRecruiterAccountIsNoLongerActive() {
        when(jwtService.parseToken("recruiter-token")).thenReturn(claims);
        when(claims.get("role", String.class)).thenReturn("RECRUITER");
        when(claims.getSubject()).thenReturn("recruiter-1");
        when(recruiterUserRepository.findByIdAndTenantId(
                "recruiter-1",
                "tenant-1"))
                .thenReturn(Mono.empty());

        StepVerifier.create(service.authorize(
                        "project-1",
                        "candidate@example.test",
                        "receiver",
                        "recruiter-token"))
                .expectError()
                .verify();

        verify(projectService, never())
                .getProjectById("project-1", "recruiter-1");
    }
}
