package com.mutex.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mutex.admin.AdminUser;
import com.mutex.admin.AdminUserRepository;
import com.mutex.auth.filter.JwtAuthFilter;
import com.mutex.auth.controller.AuthController;
import com.mutex.auth.model.TenantUser;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.repository.TenantUserRepository;
import com.mutex.auth.service.JwtService;
import com.mutex.tenant.controller.TenantAdminController;
import com.mutex.tenant.service.TenantAccessService;
import com.mutex.tenant.service.TenantRequestResolver;
import com.mutex.tenant.model.TenantSettings;
import com.mutex.recruiter.repository.ProjectAccessRepository;
import com.mutex.recruiter.controller.RecruiterController;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebHandler;
import org.springframework.web.server.handler.DefaultWebFilterChain;
import reactor.core.publisher.Mono;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthorizationPolicyTest {
    private JwtService jwtService;
    private AdminUserRepository adminUserRepository;
    private TenantUserRepository tenantUserRepository;
    private TenantAccessService tenantAccessService;
    private WebTestClient client;

    @BeforeEach
    void setUp() {
        jwtService = mock(JwtService.class);
        adminUserRepository = mock(AdminUserRepository.class);
        tenantUserRepository = mock(TenantUserRepository.class);
        tenantAccessService = mock(TenantAccessService.class);
        RecruiterUserRepository recruiterUserRepository =
                mock(RecruiterUserRepository.class);
        ProjectAccessRepository projectAccessRepository =
                mock(ProjectAccessRepository.class);
        TenantRequestResolver tenantRequestResolver =
                mock(TenantRequestResolver.class);
        when(tenantRequestResolver.resolveRequired(
                org.mockito.ArgumentMatchers.any()))
                .thenReturn(Mono.just(TenantSettings.builder()
                        .id("tenant-org")
                        .build()));
        JwtAuthFilter jwtAuthFilter = new JwtAuthFilter(
                jwtService,
                adminUserRepository,
                tenantUserRepository,
                recruiterUserRepository,
                projectAccessRepository,
                tenantAccessService,
                tenantRequestResolver,
                new ObjectMapper());
        SecurityWebFilterChain securityChain =
                new SecurityConfig(jwtAuthFilter)
                        .securityWebFilterChain(ServerHttpSecurity.http());
        List<WebFilter> filters = securityChain.getWebFilters()
                .collectList()
                .block();
        WebHandler endpoint = exchange -> {
            exchange.getResponse().setStatusCode(HttpStatus.NO_CONTENT);
            return exchange.getResponse().setComplete();
        };
        WebHandler securedEndpoint = exchange ->
                new DefaultWebFilterChain(endpoint, filters)
                        .filter(exchange);
        client = WebTestClient.bindToWebHandler(securedEndpoint).build();
    }

    @Test
    void adminCannotCallTenantRecruiterCreationApi() {
        stubAdminToken();

        client.post()
                .uri("/api/tenant-admin/recruiters")
                .header(HttpHeaders.AUTHORIZATION, "Bearer admin-token")
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void tenantAdminCanReachTenantRecruiterCreationApi() {
        stubTenantToken();

        client.post()
                .uri("/api/tenant-admin/recruiters")
                .header(HttpHeaders.AUTHORIZATION, "Bearer tenant-token")
                .exchange()
                .expectStatus().isNoContent();
    }

    @Test
    void adminCannotUseCandidateExecutionApi() {
        stubAdminToken();

        client.post()
                .uri("/api/execution/projects/session-1/run")
                .header(HttpHeaders.AUTHORIZATION, "Bearer admin-token")
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void anUnclassifiedApiRouteIsDeniedByDefault() {
        stubAdminToken();

        client.get()
                .uri("/api/new-unclassified-feature")
                .header(HttpHeaders.AUTHORIZATION, "Bearer admin-token")
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void exactCandidateInvitationPreflightRemainsPublic() {
        client.get()
                .uri("/api/auth/candidate-invitations/invitation-token")
                .exchange()
                .expectStatus().isNoContent();
    }

    @Test
    void arbitraryAuthSubpathsAreNotPublic() {
        client.get()
                .uri("/api/auth/unclassified")
                .exchange()
                .expectStatus()
                .value(status -> assertTrue(
                        status == HttpStatus.UNAUTHORIZED.value()
                                || status == HttpStatus.FORBIDDEN.value()));
    }

    @Test
    void onlyTheExactTenantLogoReadContractIsPublic() {
        client.get()
                .uri("/api/public/logos/tenant.png")
                .exchange()
                .expectStatus().isNoContent();

        client.post()
                .uri("/api/public/logos/tenant.png")
                .exchange()
                .expectStatus()
                .value(this::assertDenied);

        client.get()
                .uri("/api/public/future-storage-route")
                .exchange()
                .expectStatus()
                .value(this::assertDenied);
    }

    @Test
    void onlyTheExactContactPostContractIsPublic() {
        client.post()
                .uri("/api/public/contact")
                .exchange()
                .expectStatus().isNoContent();

        client.get()
                .uri("/api/public/contact")
                .exchange()
                .expectStatus()
                .value(this::assertDenied);

        client.post()
                .uri("/api/public/future-contact-route")
                .exchange()
                .expectStatus()
                .value(this::assertDenied);
    }

    @Test
    void onlyKnownWebSocketHandshakePathsArePublic() {
        client.get()
                .uri("/ws/terminal/session-1")
                .exchange()
                .expectStatus().isNoContent();

        client.get()
                .uri("/ws/future-handler")
                .exchange()
                .expectStatus()
                .value(this::assertDenied);
    }

    @Test
    void apiDocumentationRequiresPlatformAdminRole() {
        client.get()
                .uri("/v3/api-docs")
                .exchange()
                .expectStatus()
                .value(this::assertDenied);

        stubAdminToken();
        client.get()
                .uri("/v3/api-docs")
                .header(
                        HttpHeaders.AUTHORIZATION,
                        "Bearer admin-token")
                .exchange()
                .expectStatus().isNoContent();
    }

    @Test
    void recruiterMutationAlsoHasHandlerLevelTenantAdminGuard()
            throws Exception {
        Method method = TenantAdminController.class.getMethod(
                "createRecruiter",
                TenantAdminController.CreateRecruiterRequest.class,
                org.springframework.security.core.Authentication.class);
        PreAuthorize guard = method.getAnnotation(PreAuthorize.class);

        assertNotNull(guard);
        assertEquals("hasRole('TENANT_ADMIN')", guard.value());
    }

    @Test
    void recruiterControllerHasAHandlerLevelRoleGuard()
            throws Exception {
        PreAuthorize classGuard =
                RecruiterController.class.getAnnotation(
                        PreAuthorize.class);
        assertNotNull(classGuard);
        assertEquals(
                "hasRole('RECRUITER')",
                classGuard.value());

        Method candidateUpload = RecruiterController.class
                .getMethod(
                        "uploadRecordingSegment",
                        String.class,
                        String.class,
                        String.class,
                        int.class,
                        org.springframework.http.codec.multipart
                                .FilePart.class,
                        org.springframework.security.core
                                .Authentication.class);
        PreAuthorize candidateOverride =
                candidateUpload.getAnnotation(
                        PreAuthorize.class);
        assertNotNull(candidateOverride);
        assertEquals(
                "hasRole('CANDIDATE')",
                candidateOverride.value());
    }

    @Test
    void genericProfileMutationIsRecruiterOnly()
            throws Exception {
        Method method = AuthController.class.getMethod(
                "updateCurrentUser",
                org.springframework.security.core
                        .Authentication.class,
                com.mutex.auth.dto.UpdateProfileRequest.class);
        PreAuthorize guard = method.getAnnotation(
                PreAuthorize.class);

        assertNotNull(guard);
        assertEquals(
                "hasRole('RECRUITER')",
                guard.value());
    }

    private void assertDenied(int status) {
        assertTrue(
                status == HttpStatus.UNAUTHORIZED.value()
                        || status == HttpStatus.FORBIDDEN.value());
    }

    private void stubAdminToken() {
        Claims claims = mock(Claims.class);
        when(jwtService.parseToken("admin-token")).thenReturn(claims);
        when(claims.getSubject()).thenReturn("admin-1");
        when(claims.get("role", String.class)).thenReturn("ADMIN");
        when(adminUserRepository.findById("admin-1"))
                .thenReturn(Mono.just(AdminUser.builder()
                        .id("admin-1")
                        .build()));
    }

    private void stubTenantToken() {
        Claims claims = mock(Claims.class);
        when(jwtService.parseToken("tenant-token")).thenReturn(claims);
        when(claims.getSubject()).thenReturn("tenant-1");
        when(claims.get("role", String.class))
                .thenReturn("TENANT_ADMIN");
        when(claims.get("tenantId", String.class))
                .thenReturn("tenant-org");
        when(tenantUserRepository.findByIdAndTenantId(
                "tenant-1",
                "tenant-org"))
                .thenReturn(Mono.just(TenantUser.builder()
                        .id("tenant-1")
                        .tenantId("tenant-org")
                        .emailVerified(true)
                        .build()));
        when(tenantAccessService.isTenantActive("tenant-org"))
                .thenReturn(Mono.just(true));
    }
}
