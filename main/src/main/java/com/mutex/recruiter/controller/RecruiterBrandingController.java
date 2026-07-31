package com.mutex.recruiter.controller;

import com.mutex.auth.model.TenantUser;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.repository.TenantUserRepository;
import com.mutex.auth.security.TenantRequestScope;
import com.mutex.common.dto.ApiResponse;
import com.mutex.common.exception.ApiException;
import com.mutex.recruiter.dto.TenantBrandingResponse;
import com.mutex.tenant.model.TenantSettings;
import com.mutex.tenant.repository.TenantSettingsRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/recruiter/branding")
@RequiredArgsConstructor
@PreAuthorize("hasRole('RECRUITER')")
public class RecruiterBrandingController {
    private final RecruiterUserRepository recruiterUserRepository;
    private final TenantUserRepository tenantUserRepository;
    private final TenantSettingsRepository tenantSettingsRepository;

    @GetMapping
    public Mono<ApiResponse<TenantBrandingResponse>> getBranding(
            Authentication authentication) {
        return requireRecruiterTenant(
                        authentication.getName(),
                        TenantRequestScope.requireTenantId(authentication))
                .map(context -> ApiResponse.success(
                        TenantBrandingResponse.from(
                                context.tenantAdmin(),
                                context.settings())));
    }

    private Mono<TenantContext> requireRecruiterTenant(
            String recruiterId,
            String tenantId) {
        return recruiterUserRepository.findByIdAndTenantId(
                        recruiterId,
                        tenantId)
                .filter(recruiter -> recruiter.getActive() == 1
                        && recruiter.isEmailVerified())
                .switchIfEmpty(Mono.error(ApiException.unauthorized(
                        "Active recruiter account required")))
                .flatMap(recruiter -> {
                    if (recruiter.getTenantId() == null
                            || recruiter.getTenantId().isBlank()) {
                        return Mono.error(ApiException.forbidden(
                                "Recruiter is not assigned to a tenant"));
                    }
                    Mono<TenantUser> tenantAdmin =
                            tenantUserRepository
                                    .findFirstByTenantIdAndActiveOrderByCreatedAtAsc(
                                            recruiter.getTenantId(),
                                            1)
                                    .switchIfEmpty(Mono.error(
                                            ApiException.forbidden(
                                                    "Recruiter tenant is unavailable")));
                    Mono<TenantSettings> settings =
                            tenantSettingsRepository
                                    .findById(
                                            recruiter.getTenantId())
                                    .switchIfEmpty(Mono.defer(() ->
                                            tenantSettingsRepository
                                                    .findFirstByLegacyTenantId(
                                                            recruiter.getTenantId())))
                                    .switchIfEmpty(Mono.error(
                                            ApiException.forbidden(
                                                    "Tenant settings are unavailable")));
                    return Mono.zip(tenantAdmin, settings)
                            .map(result -> new TenantContext(
                                    result.getT1(),
                                    result.getT2()));
                });
    }

    private record TenantContext(
            TenantUser tenantAdmin,
            TenantSettings settings) {}
}
