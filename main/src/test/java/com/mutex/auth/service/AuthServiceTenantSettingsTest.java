package com.mutex.auth.service;

import com.mutex.auth.dto.LoginRequest;
import com.mutex.auth.model.RecruiterUser;
import com.mutex.auth.model.TenantUser;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.repository.TenantUserRepository;
import com.mutex.common.exception.ApiException;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.project.service.CandidateProjectReadinessService;
import com.mutex.recruiter.repository.ProjectAccessRepository;
import com.mutex.tenant.model.TenantSettings;
import com.mutex.tenant.service.TenantAccessService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTenantSettingsTest {
    @Mock
    private RecruiterUserRepository recruiterUserRepository;
    @Mock
    private TenantUserRepository tenantUserRepository;
    @Mock
    private TenantAccessService tenantAccessService;
    @Mock
    private ProjectAccessRepository projectAccessRepository;
    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private ProjectSessionRepository projectSessionRepository;
    @Mock
    private CandidateProjectReadinessService candidateProjectReadinessService;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private JwtService jwtService;
    @Mock
    private OtpService otpService;
    @Mock
    private InvitationTokenService invitationTokenService;

    @InjectMocks
    private AuthService authService;

    @Test
    void tenantAdminLoginResolvesSharedSettingsByTenantId() {
        TenantUser tenantAdmin = TenantUser.builder()
                .id("tenant-admin-2")
                .tenantId("tenant-1")
                .name("Second Admin")
                .email("admin@example.com")
                .passwordHash("encoded")
                .emailVerified(true)
                .build();
        when(tenantAccessService.activateOnFirstTenantAdminLogin(
                "tenant-1"))
                .thenReturn(Mono.just(sharedSettings()));
        when(tenantUserRepository.findByEmail("admin@example.com"))
                .thenReturn(Mono.just(tenantAdmin));
        when(passwordEncoder.matches("password", "encoded"))
                .thenReturn(true);
        when(jwtService.generateTenantToken(
                "tenant-admin-2",
                "admin@example.com",
                "TENANT_ADMIN",
                "tenant-1"))
                .thenReturn("tenant-token");

        StepVerifier.create(authService.loginTenantAdmin(
                        new LoginRequest(
                                "admin@example.com",
                                "password")))
                .assertNext(response -> {
                    assertEquals("Second Admin", response.name());
                    assertEquals("tenant-1", response.tenantId());
                    assertEquals("Shared Company", response.companyName());
                    assertEquals("#2563EB", response.themeColor());
                })
                .verifyComplete();

        verify(tenantAccessService)
                .activateOnFirstTenantAdminLogin("tenant-1");
    }

    @Test
    void recruiterLoginUsesTheSameSharedSettings() {
        RecruiterUser recruiter = RecruiterUser.builder()
                .id("recruiter-1")
                .tenantId("tenant-1")
                .name("Recruiter")
                .companyEmail("recruiter@example.com")
                .passwordHash("encoded")
                .emailVerified(true)
                .build();
        when(tenantAccessService.requireActiveSettings("tenant-1"))
                .thenReturn(Mono.just(sharedSettings()));
        when(recruiterUserRepository.findByCompanyEmail(
                "recruiter@example.com"))
                .thenReturn(Mono.just(recruiter));
        when(passwordEncoder.matches("password", "encoded"))
                .thenReturn(true);
        when(tenantUserRepository.existsByTenantIdAndActive(
                "tenant-1",
                1))
                .thenReturn(Mono.just(true));
        when(jwtService.generateTenantToken(
                "recruiter-1",
                "recruiter@example.com",
                "RECRUITER",
                "tenant-1"))
                .thenReturn("recruiter-token");

        StepVerifier.create(authService.loginRecruiter(
                        new LoginRequest(
                                "recruiter@example.com",
                                "password")))
                .assertNext(response -> {
                    assertEquals("Recruiter", response.name());
                    assertEquals("tenant-1", response.tenantId());
                    assertEquals("Shared Company", response.companyName());
                    assertEquals(
                            "logos/tenant-1.png",
                            response.companyLogoKey());
                })
                .verifyComplete();

        verify(tenantAccessService).requireActiveSettings("tenant-1");
    }

    @Test
    void inactiveTenantCannotLogIn() {
        TenantUser tenantAdmin = TenantUser.builder()
                .id("tenant-admin-1")
                .tenantId("tenant-1")
                .email("admin@example.com")
                .passwordHash("encoded")
                .emailVerified(true)
                .build();
        when(tenantUserRepository.findByEmail("admin@example.com"))
                .thenReturn(Mono.just(tenantAdmin));
        when(passwordEncoder.matches("password", "encoded"))
                .thenReturn(true);
        when(tenantAccessService.activateOnFirstTenantAdminLogin(
                "tenant-1"))
                .thenReturn(Mono.error(ApiException.forbidden(
                        "This tenant is inactive. Contact the platform administrator.")));

        StepVerifier.create(authService.loginTenantAdmin(
                        new LoginRequest(
                                "admin@example.com",
                                "password")))
                .expectErrorSatisfies(error -> assertEquals(
                        HttpStatus.FORBIDDEN,
                        ((ApiException) error).getStatus()))
                .verify();
    }

    private static TenantSettings sharedSettings() {
        return TenantSettings.builder()
                .id("tenant-1")
                .companyName("Shared Company")
                .companyLogoKey("logos/tenant-1.png")
                .themeColor("#2563EB")
                .build();
    }
}
