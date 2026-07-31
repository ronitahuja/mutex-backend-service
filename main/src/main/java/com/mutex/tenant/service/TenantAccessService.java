package com.mutex.tenant.service;

import com.mutex.common.exception.ApiException;
import com.mutex.tenant.model.TenantSettings;
import com.mutex.tenant.repository.TenantSettingsRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class TenantAccessService {
    public static final String INACTIVE_CODE = "TENANT_INACTIVE";
    public static final String INACTIVE_MESSAGE =
            "This organization has been deactivated. Please contact the administrator.";

    private final TenantSettingsRepository tenantSettingsRepository;

    public Mono<TenantSettings> requireSettings(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return Mono.error(ApiException.forbidden(
                    "Account is not assigned to a tenant"));
        }
        return findTenantSettings(tenantId)
                .switchIfEmpty(Mono.error(ApiException.forbidden(
                        "Tenant settings are unavailable")));
    }

    public Mono<TenantSettings> requireActiveSettings(String tenantId) {
        return requireSettings(tenantId)
                .flatMap(settings -> settings.isTenantActive()
                        ? Mono.just(settings)
                        : Mono.error(inactiveTenant()));
    }

    public Mono<TenantSettings> activateOnFirstTenantAdminLogin(
            String tenantId) {
        return requireSettings(tenantId)
                .flatMap(settings -> {
                    if (settings.isTenantActive()) {
                        return Mono.just(settings);
                    }
                    if (settings.getActivatedAt() != null
                            || settings.getNumberOfAdmins() <= 0) {
                        return Mono.error(inactiveTenant());
                    }
                    LocalDateTime now = LocalDateTime.now();
                    settings.setTenantActive(true);
                    settings.setActivatedAt(now);
                    settings.setUpdatedAt(now);
                    return tenantSettingsRepository.save(settings);
                });
    }

    public Mono<Boolean> isTenantActive(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return Mono.just(false);
        }
        return findTenantSettings(tenantId)
                .map(TenantSettings::isTenantActive)
                .defaultIfEmpty(false);
    }

    private Mono<TenantSettings> findTenantSettings(String tenantId) {
        return tenantSettingsRepository.findById(tenantId)
                .switchIfEmpty(Mono.defer(() ->
                        tenantSettingsRepository
                                .findFirstByLegacyTenantId(tenantId)));
    }

    public static ApiException inactiveTenant() {
        return new ApiException(
                INACTIVE_MESSAGE,
                org.springframework.http.HttpStatus.FORBIDDEN,
                INACTIVE_CODE);
    }
}
