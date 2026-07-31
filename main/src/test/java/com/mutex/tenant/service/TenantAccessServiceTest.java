package com.mutex.tenant.service;

import com.mutex.common.exception.ApiException;
import com.mutex.tenant.model.TenantSettings;
import com.mutex.tenant.repository.TenantSettingsRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TenantAccessServiceTest {
    @Mock
    private TenantSettingsRepository tenantSettingsRepository;

    private TenantAccessService tenantAccessService;

    @BeforeEach
    void setUp() {
        tenantAccessService = new TenantAccessService(
                tenantSettingsRepository);
    }

    @Test
    void activeTenantPassesValidation() {
        TenantSettings settings = settings(true);
        when(tenantSettingsRepository.findById("tenant-1"))
                .thenReturn(Mono.just(settings));

        StepVerifier.create(tenantAccessService
                        .requireActiveSettings("tenant-1"))
                .expectNext(settings)
                .verifyComplete();
    }

    @Test
    void inactiveTenantIsForbidden() {
        when(tenantSettingsRepository.findById("tenant-1"))
                .thenReturn(Mono.just(settings(false)));

        StepVerifier.create(tenantAccessService
                        .requireActiveSettings("tenant-1"))
                .expectErrorSatisfies(error -> {
                    ApiException apiError = (ApiException) error;
                    assertEquals(
                            HttpStatus.FORBIDDEN,
                            apiError.getStatus());
                    assertEquals(
                            TenantAccessService.INACTIVE_MESSAGE,
                            apiError.getMessage());
                    assertEquals(
                            TenantAccessService.INACTIVE_CODE,
                            apiError.getCode());
                })
                .verify();
    }

    @Test
    void inactiveTenantFailsJwtActivityCheck() {
        when(tenantSettingsRepository.findById("tenant-1"))
                .thenReturn(Mono.just(settings(false)));

        StepVerifier.create(tenantAccessService
                        .isTenantActive("tenant-1"))
                .expectNext(false)
                .verifyComplete();
    }

    @Test
    void firstTenantAdminLoginActivatesANewPendingTenant() {
        TenantSettings settings = settings(false);
        when(tenantSettingsRepository.findById("tenant-1"))
                .thenReturn(Mono.just(settings));
        when(tenantSettingsRepository.save(any(TenantSettings.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));

        StepVerifier.create(tenantAccessService
                        .activateOnFirstTenantAdminLogin("tenant-1"))
                .expectNext(settings)
                .verifyComplete();

        assertEquals(true, settings.isTenantActive());
        assertNotNull(settings.getActivatedAt());
    }

    @Test
    void manuallyDeactivatedTenantCannotReactivateByLoggingIn() {
        TenantSettings settings = settings(false);
        settings.setActivatedAt(java.time.LocalDateTime.now());
        when(tenantSettingsRepository.findById("tenant-1"))
                .thenReturn(Mono.just(settings));

        StepVerifier.create(tenantAccessService
                        .activateOnFirstTenantAdminLogin("tenant-1"))
                .expectErrorSatisfies(error -> assertEquals(
                        HttpStatus.FORBIDDEN,
                        ((ApiException) error).getStatus()))
                .verify();
    }

    private static TenantSettings settings(boolean active) {
        return TenantSettings.builder()
                .id("tenant-1")
                .numberOfAdmins(1)
                .tenantActive(active)
                .build();
    }
}
