package com.mutex.recruiter.controller;

import com.mutex.auth.model.RecruiterUser;
import com.mutex.auth.model.TenantUser;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.repository.TenantUserRepository;
import com.mutex.auth.security.TenantRequestScope;
import com.mutex.tenant.model.TenantSettings;
import com.mutex.tenant.repository.TenantSettingsRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.bind.annotation.PutMapping;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RecruiterBrandingControllerTest {
    @Mock
    private RecruiterUserRepository recruiterUserRepository;
    @Mock
    private TenantUserRepository tenantUserRepository;
    @Mock
    private TenantSettingsRepository tenantSettingsRepository;
    private RecruiterBrandingController controller;
    private UsernamePasswordAuthenticationToken authentication;

    @BeforeEach
    void setUp() {
        controller = new RecruiterBrandingController(
                recruiterUserRepository,
                tenantUserRepository,
                tenantSettingsRepository);
        authentication = new UsernamePasswordAuthenticationToken(
                "recruiter-1",
                null);
        authentication.setDetails(new TenantRequestScope("tenant-1"));
    }

    @Test
    void recruiterReadsBrandingFromTheAssignedTenant() {
        stubTenantLookup();

        StepVerifier.create(controller.getBranding(authentication))
                .assertNext(response -> {
                    assertEquals(
                            "Acme",
                            response.getData().companyName());
                    assertEquals(
                            "logos/tenant-1.png",
                            response.getData().companyLogoKey());
                    assertEquals(
                            "#2563EB",
                            response.getData().themeColor());
                    assertEquals(
                            "Tenant Owner",
                            response.getData().tenantAdminName());
                    assertEquals(
                            "owner@acme.test",
                            response.getData().tenantAdminEmail());
                    assertEquals(
                            "+91 90000 00000",
                            response.getData().tenantAdminPhone());
                })
                .verifyComplete();
    }

    @Test
    void recruiterBrandingContractIsReadOnly() {
        assertFalse(java.util.Arrays.stream(
                        RecruiterBrandingController.class
                                .getDeclaredMethods())
                .anyMatch(method ->
                        method.isAnnotationPresent(PutMapping.class)));
    }

    private TenantContext stubTenantLookup() {
        RecruiterUser recruiter = RecruiterUser.builder()
                .id("recruiter-1")
                .tenantId("tenant-1")
                .active(1)
                .emailVerified(true)
                .build();
        TenantUser tenantAdmin = TenantUser.builder()
                .id("tenant-admin-1")
                .tenantId("tenant-1")
                .name("Tenant Owner")
                .email("owner@acme.test")
                .phone("+91 90000 00000")
                .build();
        TenantSettings settings = TenantSettings.builder()
                .id("tenant-1")
                .companyName("Acme")
                .companyLogoKey("logos/tenant-1.png")
                .themeColor("#2563EB")
                .updatedAt(java.time.LocalDateTime.now())
                .build();
        when(recruiterUserRepository.findByIdAndTenantId(
                "recruiter-1",
                "tenant-1"))
                .thenReturn(Mono.just(recruiter));
        when(tenantUserRepository
                .findFirstByTenantIdAndActiveOrderByCreatedAtAsc(
                        "tenant-1",
                        1))
                .thenReturn(Mono.just(tenantAdmin));
        when(tenantSettingsRepository.findById("tenant-1"))
                .thenReturn(Mono.just(settings));
        return new TenantContext(tenantAdmin, settings);
    }

    private record TenantContext(
            TenantUser tenantAdmin,
            TenantSettings settings) {}
}
