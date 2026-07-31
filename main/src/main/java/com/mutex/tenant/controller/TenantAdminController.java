package com.mutex.tenant.controller;

import com.mutex.auth.model.RecruiterUser;
import com.mutex.auth.model.TenantUser;
import com.mutex.auth.model.UserRole;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.repository.TenantUserRepository;
import com.mutex.auth.service.JwtService;
import com.mutex.auth.service.OtpService;
import com.mutex.auth.service.PublicAuthRateLimitService;
import com.mutex.auth.security.TenantRequestScope;
import com.mutex.common.dto.ApiResponse;
import com.mutex.common.dto.PageResponse;
import com.mutex.common.exception.ApiException;
import com.mutex.common.pagination.PageSpec;
import com.mutex.common.pagination.ReactivePageService;
import com.mutex.storage.R2StorageService;
import com.mutex.tenant.dto.RecruiterDirectoryResponse;
import com.mutex.tenant.dto.TenantAdminResponse;
import com.mutex.tenant.model.TenantSettings;
import com.mutex.tenant.repository.TenantSettingsRepository;
import com.mutex.tenant.service.TenantBrandingPolicy;
import com.mutex.tenant.service.TenantRequestResolver;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.http.codec.multipart.FormFieldPart;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/tenant-admin")
@RequiredArgsConstructor
@Slf4j
public class TenantAdminController {

    private final TenantUserRepository tenantUserRepository;
    private final RecruiterUserRepository recruiterUserRepository;
    private final TenantSettingsRepository tenantSettingsRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final OtpService otpService;
    private final PublicAuthRateLimitService publicAuthRateLimitService;
    private final R2StorageService r2StorageService;
    private final ReactivePageService reactivePageService;
    private final TenantRequestResolver tenantRequestResolver;

    @GetMapping("/me")
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public Mono<ApiResponse<TenantAdminResponse>> getProfile(
            Authentication auth) {
        return tenantUserRepository.findByIdAndTenantId(
                        auth.getName(),
                        TenantRequestScope.requireTenantId(auth))
                .switchIfEmpty(Mono.error(ApiException.notFound("Tenant Admin not found")))
                .flatMap(this::tenantAdminResponse)
                .map(user -> ApiResponse.success("ok", user));
    }

    @PutMapping("/me")
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public Mono<ApiResponse<TenantAdminResponse>> updateProfile(
            @Valid @RequestBody UpdateProfileRequest req,
            Authentication auth) {
        return tenantUserRepository.findByIdAndTenantId(
                        auth.getName(),
                        TenantRequestScope.requireTenantId(auth))
                .switchIfEmpty(Mono.error(ApiException.notFound("Tenant Admin not found")))
                .flatMap(user -> {
                    user.setName(req.name());
                    user.setUpdatedAt(LocalDateTime.now());
                    return tenantUserRepository.save(user);
                })
                .flatMap(this::tenantAdminResponse)
                .map(saved -> ApiResponse.success(
                        "Profile updated",
                        saved));
    }

    @PutMapping(
            value = "/branding",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public Mono<ApiResponse<TenantAdminResponse>> updateBranding(
            @RequestPart("companyName") FormFieldPart companyNamePart,
            @RequestPart("themeColor") FormFieldPart themeColorPart,
            @RequestPart(value = "file", required = false)
            FilePart filePart,
            Authentication auth) {
        String companyName = TenantBrandingPolicy.requireCompanyName(
                companyNamePart.value());
        String themeColor = TenantBrandingPolicy.requireThemeColor(
                themeColorPart.value());

        return tenantUserRepository.findByIdAndTenantId(
                        auth.getName(),
                        TenantRequestScope.requireTenantId(auth))
                .switchIfEmpty(Mono.error(ApiException.unauthorized(
                        "Active tenant admin account required")))
                .flatMap(tenantAdmin -> requireTenantSettings(
                                tenantAdmin.getTenantId())
                        .flatMap(settings -> {
                            if (!hasStoredLogo(settings)
                                    && filePart == null) {
                                return Mono.error(ApiException.badRequest(
                                        "Company logo is required"));
                            }

                            Mono<TenantSettings> brandingUpdate =
                                    filePart == null
                                            ? Mono.just(settings)
                                            : saveLogo(settings, filePart);
                            return brandingUpdate.flatMap(updatedSettings -> {
                                updatedSettings.setCompanyName(companyName);
                                updatedSettings.setThemeColor(themeColor);
                                updatedSettings.setUpdatedAt(
                                        LocalDateTime.now());
                                return tenantSettingsRepository
                                        .save(updatedSettings)
                                        .map(saved -> TenantAdminResponse.from(
                                                tenantAdmin,
                                                saved));
                            });
                        }))
                .map(saved -> ApiResponse.success(
                        "Organization branding updated",
                        saved));
    }

    @GetMapping("/recruiters")
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public Mono<ApiResponse<PageResponse<RecruiterDirectoryResponse>>>
            listRecruiters(
            Authentication auth,
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "20") Integer size,
            @RequestParam(defaultValue = "") String search,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDirection,
            @RequestParam(required = false) Boolean emailVerified) {
        PageSpec spec = PageSpec.of(
                page,
                size,
                search,
                sortBy,
                sortDirection,
                Map.of(
                        "name", "name",
                        "companyEmail", "companyEmail",
                        "emailVerified", "emailVerified",
                        "createdBy", "createdBy",
                        "createdAt", "createdAt"),
                "createdAt",
                Sort.Direction.DESC);
        return tenantUserRepository.findByIdAndTenantId(
                        auth.getName(),
                        TenantRequestScope.requireTenantId(auth))
                .switchIfEmpty(Mono.error(ApiException.unauthorized(
                        "Active tenant admin account required")))
                .flatMap(tenantAdmin -> {
                    Query query = new Query(new Criteria().andOperator(
                            Criteria.where("active").is(1),
                            Criteria.where("tenantId")
                                    .is(tenantAdmin.getTenantId())));
                    if (!spec.search().isBlank()) {
                        query.addCriteria(new Criteria().orOperator(
                                Criteria.where("name")
                                        .regex(spec.searchPattern()),
                                Criteria.where("companyEmail")
                                        .regex(spec.searchPattern()),
                                Criteria.where("createdBy")
                                        .regex(spec.searchPattern())));
                    }
                    if (emailVerified != null) {
                        query.addCriteria(Criteria.where("emailVerified")
                                .is(emailVerified));
                    }
                    return reactivePageService.find(
                                    query,
                                    spec,
                                    RecruiterUser.class)
                            .flatMap(result -> addCreatorNames(
                                    result,
                                    tenantAdmin.getTenantId()));
                })
                .map(ApiResponse::success);
    }

    private Mono<PageResponse<RecruiterDirectoryResponse>> addCreatorNames(
            PageResponse<RecruiterUser> recruiters,
            String tenantId) {
        Set<String> creatorKeys = recruiters.items().stream()
                .map(RecruiterUser::getCreatedBy)
                .filter(this::isNamedCreator)
                .collect(java.util.stream.Collectors.toCollection(
                        LinkedHashSet::new));

        if (creatorKeys.isEmpty()) {
            return Mono.just(recruiters.map(recruiter ->
                    RecruiterDirectoryResponse.from(
                            recruiter,
                            creatorDisplayName(
                                    recruiter.getCreatedBy(),
                                    Map.of()))));
        }

        return tenantUserRepository.findCreatorAccounts(
                        tenantId,
                        creatorKeys)
                .collectList()
                .map(creators -> {
                    Map<String, String> namesByCreatorKey = new HashMap<>();
                    creators.forEach(creator -> {
                        namesByCreatorKey.put(
                                creator.getId(),
                                creator.getName());
                        namesByCreatorKey.put(
                                creator.getEmail(),
                                creator.getName());
                    });
                    return recruiters.map(recruiter ->
                            RecruiterDirectoryResponse.from(
                                    recruiter,
                                    creatorDisplayName(
                                            recruiter.getCreatedBy(),
                                            namesByCreatorKey)));
                });
    }

    private boolean isNamedCreator(String creatorKey) {
        return creatorKey != null
                && !creatorKey.isBlank()
                && !RecruiterUser.SYSTEM_CREATOR.equalsIgnoreCase(
                        creatorKey);
    }

    private String creatorDisplayName(
            String creatorKey,
            Map<String, String> namesByCreatorKey) {
        if (!isNamedCreator(creatorKey)) {
            return "System";
        }
        return namesByCreatorKey.getOrDefault(
                creatorKey,
                "Unknown tenant admin");
    }

    @PostMapping("/recruiters")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public Mono<ApiResponse<RecruiterUser>> createRecruiter(
            @Valid @RequestBody CreateRecruiterRequest req,
            Authentication auth) {
        return tenantUserRepository.findByIdAndTenantId(
                        auth.getName(),
                        TenantRequestScope.requireTenantId(auth))
                .switchIfEmpty(Mono.error(ApiException.unauthorized("Not a tenant admin")))
                .flatMap(tenantAdmin -> requireTenantSettings(
                                tenantAdmin.getTenantId())
                        .flatMap(settings -> recruiterUserRepository
                                .existsByCompanyEmailAndTenantIdAndActive(
                                        req.companyEmail(),
                                        tenantAdmin.getTenantId(),
                                        1)
                                .flatMap(exists -> {
                                    if (exists) return Mono.error(ApiException.conflict("Email already registered"));
                                    String recruiterId = UUID.randomUUID().toString();
                                    String onboardingToken = jwtService.generateOnboardingToken(
                                            recruiterId,
                                            req.companyEmail(),
                                            tenantAdmin.getTenantId());
                                    RecruiterUser r = RecruiterUser.builder()
                                            .id(recruiterId)
                                            .name(req.name())
                                            .companyEmail(req.companyEmail())
                                            .tenantId(tenantAdmin.getTenantId())
                                            .createdBy(tenantAdmin.getId())
                                            .role(UserRole.RECRUITER)
                                            .emailVerified(false)
                                            .createdAt(LocalDateTime.now())
                                            .updatedAt(LocalDateTime.now())
                                            .build();
                                    return recruiterUserRepository.save(r)
                                            .flatMap(saved -> otpService
                                                    .sendRecruiterOnboardingEmail(
                                                            req.companyEmail(),
                                                            onboardingToken,
                                                            settings)
                                                    .thenReturn(saved));
                                }))
                )
                .map(saved -> {
                    saved.setPasswordHash(null);
                    return ApiResponse.success(
                            "Recruiter invitation sent",
                            saved);
                });
    }

    @DeleteMapping("/recruiters/{id}")
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public Mono<ApiResponse<Void>> deleteRecruiter(@PathVariable String id, Authentication auth) {
        String tenantId = TenantRequestScope.requireTenantId(auth);
        return tenantUserRepository.findByIdAndTenantId(
                        auth.getName(),
                        tenantId)
                .switchIfEmpty(Mono.error(ApiException.unauthorized(
                        "Active tenant admin account required")))
                .flatMap(tenantAdmin ->
                        recruiterUserRepository.findByIdAndTenantId(
                                id,
                                tenantId)
                                .switchIfEmpty(Mono.error(
                                        ApiException.notFound(
                                                "Recruiter not found")))
                                .flatMap(recruiter -> {
                                    if (!tenantAdmin.getTenantId().equals(
                                            recruiter.getTenantId())) {
                                        return Mono.error(
                                                ApiException.forbidden(
                                                        "Not your recruiter"));
                                    }
                                    recruiter.setActive(0);
                                    recruiter.setCompanyEmail(
                                            recruiter.getCompanyEmail()
                                                    + "_deleted_"
                                                    + System.currentTimeMillis());
                                    return recruiterUserRepository.save(
                                            recruiter);
                                }))
                .thenReturn(ApiResponse.success("Recruiter removed", null));
    }

    // Onboarding endpoints
    @PostMapping("/public/onboard")
    public Mono<ApiResponse<String>> onboard(
            @Valid @RequestBody OnboardRequest req,
            ServerWebExchange exchange) {
        if (!jwtService.isValid(req.token())) {
            return Mono.error(ApiException.badRequest("Invalid or expired token"));
        }
        
        String userId = jwtService.getUserId(req.token());
        String role = jwtService.getRole(req.token());
        
        if (!"ONBOARDING".equals(role)) {
            return Mono.error(ApiException.badRequest("Invalid token purpose"));
        }

        String email = jwtService.getEmail(req.token());
        String tokenTenantId = jwtService.getTenantId(req.token());
        return tenantRequestResolver.resolveRequired(exchange)
                .filter(settings -> settings.getId().equals(tokenTenantId))
                .switchIfEmpty(Mono.error(ApiException.badRequest(
                        "This onboarding link belongs to another organization")))
                .then(publicAuthRateLimitService.checkOnboarding(
                        tokenTenantId,
                        req.token()))
                .then(tenantUserRepository
                        .findByIdAndTenantId(userId, tokenTenantId)
                        .flatMap(user -> activateTenantUser(
                                user,
                                email,
                                req.password()).thenReturn("ok"))
                        .switchIfEmpty(recruiterUserRepository
                                .findByIdAndTenantId(
                                        userId,
                                        tokenTenantId)
                                .flatMap(user -> activateRecruiterUser(
                                        user,
                                        email,
                                        req.password()).thenReturn("ok")))
                        .switchIfEmpty(Mono.error(ApiException.badRequest(
                                "User not found"))))
                .map(ignored -> ApiResponse.success(
                        "Password set successfully. You can now login.",
                        "ok"));
    }

    private Mono<TenantUser> activateTenantUser(
            TenantUser user,
            String tokenEmail,
            String password) {
        if (user.getActive() != 1) {
            return Mono.error(ApiException.forbidden(
                    "This account invitation has been revoked"));
        }
        if (!user.getEmail().equalsIgnoreCase(tokenEmail)) {
            return Mono.error(ApiException.badRequest(
                    "Invalid onboarding token"));
        }
        if (user.isEmailVerified()) {
            return Mono.error(ApiException.conflict(
                    "This account is already active"));
        }
        if (user.getTenantId() == null
                || user.getTenantId().isBlank()) {
            return Mono.error(ApiException.conflict(
                    "Tenant administrator is not assigned to a tenant"));
        }
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setEmailVerified(true);
        user.setUpdatedAt(LocalDateTime.now());
        return tenantUserRepository.save(user)
                .flatMap(savedUser -> tenantUserRepository
                        .countByTenantIdAndActive(
                                user.getTenantId(),
                                1)
                        .flatMap(activeAdminCount ->
                                requireTenantSettings(
                                        user.getTenantId())
                                        .flatMap(settings -> {
                                            settings.setNumberOfAdmins(
                                                    Math.toIntExact(
                                                            activeAdminCount));
                                            settings.setUpdatedAt(
                                                    LocalDateTime.now());
                                            return tenantSettingsRepository
                                                    .save(settings)
                                                    .thenReturn(savedUser);
                                        })));
    }

    private Mono<RecruiterUser> activateRecruiterUser(
            RecruiterUser user,
            String tokenEmail,
            String password) {
        if (user.getActive() != 1) {
            return Mono.error(ApiException.forbidden(
                    "This account invitation has been revoked"));
        }
        if (!user.getCompanyEmail().equalsIgnoreCase(tokenEmail)) {
            return Mono.error(ApiException.badRequest(
                    "Invalid onboarding token"));
        }
        if (user.isEmailVerified()) {
            return Mono.error(ApiException.conflict(
                    "This account is already active"));
        }
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setEmailVerified(true);
        user.setUpdatedAt(LocalDateTime.now());
        return recruiterUserRepository.save(user);
    }

    private Mono<TenantAdminResponse> tenantAdminResponse(
            TenantUser tenantAdmin) {
        return requireTenantSettings(tenantAdmin.getTenantId())
                .map(settings -> TenantAdminResponse.from(
                        tenantAdmin,
                        settings));
    }

    private Mono<TenantSettings> requireTenantSettings(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return Mono.error(ApiException.conflict(
                    "Tenant administrator is not assigned to a tenant"));
        }
        return tenantSettingsRepository.findById(tenantId)
                .switchIfEmpty(Mono.defer(() ->
                        tenantSettingsRepository
                                .findFirstByLegacyTenantId(tenantId)))
                .switchIfEmpty(Mono.error(ApiException.conflict(
                        "Tenant settings are unavailable")));
    }

    private Mono<TenantSettings> saveLogo(
            TenantSettings settings,
            FilePart filePart) {
        String filename = filePart.filename();
        String extension = filename.contains(".")
                ? filename.substring(filename.lastIndexOf("."))
                : "";
        return r2StorageService.saveLogo(
                        settings.getId(),
                        filePart,
                        extension)
                .map(logoKey -> {
                    settings.setCompanyLogoKey(logoKey);
                    return settings;
                });
    }

    private static boolean hasStoredLogo(TenantSettings settings) {
        return settings.getCompanyLogoKey() != null
                && !settings.getCompanyLogoKey().isBlank();
    }

    public record CreateRecruiterRequest(
            @NotBlank(message = "Name is required")
            @Size(min = 2, max = 120,
                    message = "Name must be between 2 and 120 characters")
            String name,
            @NotBlank(message = "Email is required")
            @Email(message = "Enter a valid email address")
            @Size(max = 254, message = "Email is too long")
            String companyEmail) {
        public CreateRecruiterRequest {
            if (name != null) name = name.trim();
            if (companyEmail != null) {
                companyEmail = companyEmail.trim()
                        .toLowerCase(Locale.ROOT);
            }
        }
    }

    public record OnboardRequest(
            @NotBlank(message = "Onboarding token is required")
            String token,
            @NotBlank(message = "Password is required")
            @Size(min = 8, max = 128,
                    message = "Password must be between 8 and 128 characters")
            String password) {}
    public record UpdateProfileRequest(
            @NotBlank(message = "Name is required")
            @Size(min = 2, max = 120, message = "Name must be between 2 and 120 characters")
            String name) {
        public UpdateProfileRequest {
            if (name != null) name = name.trim();
        }
    }
}
