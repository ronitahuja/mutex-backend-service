package com.mutex.auth.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mutex.admin.AdminUserRepository;
import com.mutex.admin.AdminUser;
import com.mutex.auth.model.RecruiterUser;
import com.mutex.auth.model.TenantUser;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.repository.TenantUserRepository;
import com.mutex.auth.service.JwtService;
import com.mutex.common.exception.ApiException;
import com.mutex.recruiter.model.ProjectAccess;
import com.mutex.recruiter.repository.ProjectAccessRepository;
import com.mutex.tenant.service.TenantAccessService;
import com.mutex.tenant.service.TenantRequestResolver;
import com.mutex.tenant.model.TenantSettings;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JwtAuthFilterTest {
    @Mock
    private JwtService jwtService;
    @Mock
    private AdminUserRepository adminUserRepository;
    @Mock
    private TenantUserRepository tenantUserRepository;
    @Mock
    private RecruiterUserRepository recruiterUserRepository;
    @Mock
    private ProjectAccessRepository projectAccessRepository;
    @Mock
    private TenantAccessService tenantAccessService;
    @Mock
    private TenantRequestResolver tenantRequestResolver;
    @Mock
    private WebFilterChain chain;
    @Mock
    private Claims claims;

    private JwtAuthFilter filter;

    @BeforeEach
    void setUp() {
        filter = new JwtAuthFilter(
                jwtService,
                adminUserRepository,
                tenantUserRepository,
                recruiterUserRepository,
                projectAccessRepository,
                tenantAccessService,
                tenantRequestResolver,
                new ObjectMapper());
        org.mockito.Mockito.lenient()
                .when(tenantRequestResolver.resolveRequired(any()))
                .thenReturn(Mono.just(TenantSettings.builder()
                        .id("tenant-org")
                        .build()));
    }

    @Test
    void rejectsADeactivatedTenantAdminEvenWhenTheJwtIsStillValid() {
        stubToken("tenant-token", "tenant-1", "TENANT_ADMIN");
        when(tenantUserRepository.findByIdAndTenantId(
                "tenant-1",
                "tenant-org"))
                .thenReturn(Mono.empty());
        MockServerWebExchange exchange = exchange("tenant-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .verifyComplete();

        assertEquals(HttpStatus.UNAUTHORIZED,
                exchange.getResponse().getStatusCode());
        verify(chain, never()).filter(any());
    }

    @Test
    void rejectsSoftDeletedTenantAdminEvenWhenTheJwtIsStillValid() {
        stubToken("tenant-token", "tenant-1", "TENANT_ADMIN");
        when(tenantUserRepository.findByIdAndTenantId(
                "tenant-1",
                "tenant-org"))
                .thenReturn(Mono.just(TenantUser.builder()
                        .id("tenant-1")
                        .tenantId("tenant-org")
                        .role(com.mutex.auth.model.UserRole.TENANT_ADMIN)
                        .active(0)
                        .emailVerified(true)
                        .build()));
        MockServerWebExchange exchange = exchange("tenant-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .verifyComplete();

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                exchange.getResponse().getStatusCode());
        verify(tenantAccessService, never()).isTenantActive(any());
        verify(chain, never()).filter(any());
    }

    @Test
    void allowsAnActiveTenantAdminToReachRoleAuthorization() {
        stubToken("tenant-token", "tenant-1", "TENANT_ADMIN");
        when(tenantUserRepository.findByIdAndTenantId(
                "tenant-1",
                "tenant-org"))
                .thenReturn(Mono.just(TenantUser.builder()
                        .id("tenant-1")
                        .tenantId("tenant-org")
                        .role(com.mutex.auth.model.UserRole.TENANT_ADMIN)
                        .emailVerified(true)
                        .build()));
        when(tenantAccessService.isTenantActive("tenant-org"))
                .thenReturn(Mono.just(true));
        when(chain.filter(any())).thenReturn(Mono.empty());
        MockServerWebExchange exchange = exchange("tenant-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .verifyComplete();

        verify(tenantUserRepository).findByIdAndTenantId(
                "tenant-1",
                "tenant-org");
        verify(tenantAccessService).isTenantActive("tenant-org");
        verify(chain).filter(exchange);
    }

    @Test
    void rejectsTenantTokenOnAnotherTenantSubdomain() {
        stubToken("tenant-token", "tenant-1", "TENANT_ADMIN");
        when(tenantRequestResolver.resolveRequired(any()))
                .thenReturn(Mono.just(TenantSettings.builder()
                        .id("different-tenant")
                        .build()));
        when(tenantUserRepository.findByIdAndTenantId(
                "tenant-1",
                "different-tenant"))
                .thenReturn(Mono.empty());
        MockServerWebExchange exchange = exchange("tenant-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .verifyComplete();

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                exchange.getResponse().getStatusCode());
        verify(tenantAccessService, never())
                .isTenantActive(any());
        verify(chain, never()).filter(any());
    }

    @Test
    void rejectsAnExistingTenantAdminWhenTheTenantIsInactive() {
        stubToken("tenant-token", "tenant-1", "TENANT_ADMIN");
        when(tenantUserRepository.findByIdAndTenantId(
                "tenant-1",
                "tenant-org"))
                .thenReturn(Mono.just(TenantUser.builder()
                        .id("tenant-1")
                        .tenantId("tenant-org")
                        .role(com.mutex.auth.model.UserRole.TENANT_ADMIN)
                        .emailVerified(true)
                        .build()));
        when(tenantAccessService.isTenantActive("tenant-org"))
                .thenReturn(Mono.just(false));
        MockServerWebExchange exchange = exchange("tenant-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .verifyComplete();

        assertEquals(
                HttpStatus.FORBIDDEN,
                exchange.getResponse().getStatusCode());
        assertTrue(exchange.getResponse()
                .getBodyAsString()
                .block()
                .contains(TenantAccessService.INACTIVE_CODE));
        verify(chain, never()).filter(any());
    }

    @Test
    void rejectsAnExistingRecruiterWhenTheTenantIsInactive() {
        stubToken("recruiter-token", "recruiter-1", "RECRUITER");
        when(recruiterUserRepository.findByIdAndTenantId(
                "recruiter-1",
                "tenant-org"))
                .thenReturn(Mono.just(RecruiterUser.builder()
                        .id("recruiter-1")
                        .tenantId("tenant-org")
                        .role(com.mutex.auth.model.UserRole.RECRUITER)
                        .emailVerified(true)
                        .build()));
        when(tenantAccessService.isTenantActive("tenant-org"))
                .thenReturn(Mono.just(false));
        MockServerWebExchange exchange = exchange("recruiter-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .verifyComplete();

        assertEquals(
                HttpStatus.FORBIDDEN,
                exchange.getResponse().getStatusCode());
        verify(chain, never()).filter(any());
    }

    @Test
    void rejectsUnverifiedRecruiterEvenWithAValidJwt() {
        stubToken(
                "recruiter-token",
                "recruiter-1",
                "RECRUITER");
        when(recruiterUserRepository.findByIdAndTenantId(
                "recruiter-1",
                "tenant-org"))
                .thenReturn(Mono.just(RecruiterUser.builder()
                        .id("recruiter-1")
                        .tenantId("tenant-org")
                        .role(com.mutex.auth.model.UserRole.RECRUITER)
                        .emailVerified(false)
                        .build()));
        MockServerWebExchange exchange =
                exchange("recruiter-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .verifyComplete();

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                exchange.getResponse().getStatusCode());
        verify(tenantAccessService, never())
                .isTenantActive(any());
        verify(chain, never()).filter(any());
    }

    @Test
    void rejectsSoftDeletedRecruiterEvenWithAValidJwt() {
        stubToken(
                "recruiter-token",
                "recruiter-1",
                "RECRUITER");
        when(recruiterUserRepository.findByIdAndTenantId(
                "recruiter-1",
                "tenant-org"))
                .thenReturn(Mono.just(RecruiterUser.builder()
                        .id("recruiter-1")
                        .tenantId("tenant-org")
                        .role(com.mutex.auth.model.UserRole.RECRUITER)
                        .active(0)
                        .emailVerified(true)
                        .build()));
        MockServerWebExchange exchange =
                exchange("recruiter-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .verifyComplete();

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                exchange.getResponse().getStatusCode());
        verify(tenantAccessService, never()).isTenantActive(any());
        verify(chain, never()).filter(any());
    }

    @Test
    void allowsScopedCandidateWhenTheOwningTenantIsActive() {
        stubCandidateToken();
        stubActiveCandidateAccess();
        when(tenantAccessService.isTenantActive("tenant-org"))
                .thenReturn(Mono.just(true));
        when(chain.filter(any())).thenReturn(Mono.empty());
        MockServerWebExchange exchange = exchange("candidate-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .verifyComplete();

        verify(chain).filter(exchange);
    }

    @Test
    void rejectsScopedCandidateWhenTheOwningTenantIsInactive() {
        stubCandidateToken();
        stubActiveCandidateAccess();
        when(tenantAccessService.isTenantActive("tenant-org"))
                .thenReturn(Mono.just(false));
        MockServerWebExchange exchange = exchange("candidate-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .verifyComplete();

        assertEquals(
                HttpStatus.FORBIDDEN,
                exchange.getResponse().getStatusCode());
        assertTrue(exchange.getResponse()
                .getBodyAsString()
                .block()
                .contains(TenantAccessService.INACTIVE_CODE));
        verify(chain, never()).filter(any());
    }

    @Test
    void rejectsLegacyCandidateTokenWithoutTenantScope() {
        stubToken(
                "candidate-token",
                "candidate@example.com",
                "CANDIDATE");
        MockServerWebExchange exchange = exchange("candidate-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .verifyComplete();

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                exchange.getResponse().getStatusCode());
        verify(tenantAccessService, never())
                .isTenantActive(any());
        verify(chain, never()).filter(any());
    }

    @Test
    void rejectsCandidateTokenAfterItsExactInvitationIsRevoked() {
        stubCandidateToken();
        when(projectAccessRepository.findByIdAndTenantId(
                "access-1",
                "tenant-org"))
                .thenReturn(Mono.empty());
        MockServerWebExchange exchange = exchange("candidate-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .verifyComplete();

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                exchange.getResponse().getStatusCode());
        verify(tenantAccessService, never())
                .isTenantActive(any());
        verify(chain, never()).filter(any());
    }

    @Test
    void rejectsCandidateTokenWhoseInvitationScopeDoesNotMatch() {
        stubCandidateToken();
        when(projectAccessRepository.findByIdAndTenantId(
                "access-1",
                "tenant-org"))
                .thenReturn(Mono.just(ProjectAccess.builder()
                        .id("access-1")
                        .projectId("different-project")
                        .candidateEmail("candidate@example.com")
                        .otpVerified(true)
                        .startedAt(LocalDateTime.now())
                        .build()));
        MockServerWebExchange exchange = exchange("candidate-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .verifyComplete();

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                exchange.getResponse().getStatusCode());
        verify(tenantAccessService, never())
                .isTenantActive(any());
        verify(chain, never()).filter(any());
    }

    @Test
    void onboardingTokensCannotBecomeGeneralApiAuthentication() {
        stubToken("onboarding-token", "tenant-1", "ONBOARDING");
        MockServerWebExchange exchange = exchange("onboarding-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .verifyComplete();

        assertEquals(HttpStatus.UNAUTHORIZED,
                exchange.getResponse().getStatusCode());
        verify(chain, never()).filter(any());
    }

    @Test
    void failsClosedWhenAccountStatusCannotBeChecked() {
        stubToken("admin-token", "admin-1", "ADMIN");
        when(adminUserRepository.findById("admin-1"))
                .thenReturn(Mono.error(new IllegalStateException(
                        "database unavailable")));
        MockServerWebExchange exchange = exchange("admin-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .verifyComplete();

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
                exchange.getResponse().getStatusCode());
        verify(chain, never()).filter(any());
    }

    @Test
    void rejectsSoftDeletedPlatformAdminEvenWhenTheJwtIsStillValid() {
        stubToken("admin-token", "admin-1", "ADMIN");
        when(adminUserRepository.findById("admin-1"))
                .thenReturn(Mono.just(AdminUser.builder()
                        .id("admin-1")
                        .active(0)
                        .build()));
        MockServerWebExchange exchange = exchange("admin-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .verifyComplete();

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                exchange.getResponse().getStatusCode());
        verify(chain, never()).filter(any());
    }

    @Test
    void doesNotConvertDownstreamDomainErrorsIntoAuthenticationFailures() {
        stubToken("tenant-token", "tenant-1", "TENANT_ADMIN");
        when(tenantUserRepository.findByIdAndTenantId(
                "tenant-1",
                "tenant-org"))
                .thenReturn(Mono.just(TenantUser.builder()
                        .id("tenant-1")
                        .tenantId("tenant-org")
                        .role(com.mutex.auth.model.UserRole.TENANT_ADMIN)
                        .emailVerified(true)
                        .build()));
        when(tenantAccessService.isTenantActive("tenant-org"))
                .thenReturn(Mono.just(true));
        ApiException downstream = ApiException.forbidden("ownership denied");
        when(chain.filter(any())).thenReturn(Mono.error(downstream));
        MockServerWebExchange exchange = exchange("tenant-token");

        StepVerifier.create(filter.filter(exchange, chain))
                .expectErrorMatches(error -> error == downstream)
                .verify();
    }

    private void stubToken(String token, String subject, String role) {
        when(jwtService.parseToken(token)).thenReturn(claims);
        when(claims.getSubject()).thenReturn(subject);
        when(claims.get("role", String.class)).thenReturn(role);
        if ("TENANT_ADMIN".equals(role)
                || "RECRUITER".equals(role)) {
            org.mockito.Mockito.lenient()
                    .when(claims.get("tenantId", String.class))
                    .thenReturn("tenant-org");
        }
    }

    private void stubCandidateToken() {
        stubToken(
                "candidate-token",
                "candidate@example.com",
                "CANDIDATE");
        when(claims.get("tenantId", String.class))
                .thenReturn("tenant-org");
        when(claims.get("projectId", String.class))
                .thenReturn("project-1");
        when(claims.get("projectAccessId", String.class))
                .thenReturn("access-1");
        when(claims.get("email", String.class))
                .thenReturn("candidate@example.com");
    }

    private void stubActiveCandidateAccess() {
        when(projectAccessRepository.findByIdAndTenantId(
                "access-1",
                "tenant-org"))
                .thenReturn(Mono.just(ProjectAccess.builder()
                        .id("access-1")
                        .projectId("project-1")
                        .candidateEmail("candidate@example.com")
                        .otpVerified(true)
                        .startedAt(LocalDateTime.now())
                        .build()));
    }

    private MockServerWebExchange exchange(String token) {
        return MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/tenant-admin/recruiters")
                        .header(HttpHeaders.AUTHORIZATION,
                                "Bearer " + token)
                        .build());
    }
}
