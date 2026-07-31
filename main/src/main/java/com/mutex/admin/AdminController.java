package com.mutex.admin;

import com.mutex.auth.model.UserRole;
import com.mutex.auth.model.RecruiterUser;
import com.mutex.auth.model.TenantUser;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.repository.TenantUserRepository;
import com.mutex.auth.service.OtpService;
import com.mutex.auth.service.JwtService;
import com.mutex.common.dto.ApiResponse;
import com.mutex.common.dto.PageResponse;
import com.mutex.common.exception.ApiException;
import com.mutex.common.pagination.PageSpec;
import com.mutex.common.pagination.ReactivePageService;
import com.mutex.storage.R2StorageService;
import com.mutex.tenant.dto.TenantAdminResponse;
import com.mutex.tenant.dto.TenantSettingsResponse;
import com.mutex.tenant.model.TenantSettings;
import com.mutex.tenant.repository.TenantSettingsRepository;
import com.mutex.tenant.service.TenantBrandingPolicy;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminController {
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final Pattern PHONE_PATTERN = Pattern.compile(
            "^[+0-9() .-]{5,30}$");
    private final AdminUserRepository adminUserRepository;
    private final TenantUserRepository tenantUserRepository;
    private final RecruiterUserRepository recruiterUserRepository;
    private final TenantSettingsRepository tenantSettingsRepository;
    private final R2StorageService r2StorageService;
    private final OtpService otpService;
    private final JwtService jwtService;
    private final ReactivePageService reactivePageService;

    // ─── TENANT ENDPOINTS ─────────────────────────────────────────────────────────

    @GetMapping("/tenants")
    public Mono<ApiResponse<PageResponse<TenantSettingsResponse>>> listTenants(
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "20") Integer size,
            @RequestParam(defaultValue = "") String search,
            @RequestParam(defaultValue = "companyName") String sortBy,
            @RequestParam(defaultValue = "asc") String sortDirection,
            @RequestParam(required = false) String status) {
        PageSpec spec = PageSpec.of(
                page,
                size,
                search,
                sortBy,
                sortDirection,
                Map.of(
                        "companyName", "companyName",
                        "subdomain", "subdomain",
                        "numberOfAdmins", "numberOfAdmins",
                        "tenantActive", "tenantActive",
                        "createdAt", "createdAt",
                        "updatedAt", "updatedAt"),
                "companyName",
                Sort.Direction.ASC);
        Query query = new Query();
        if (!spec.search().isBlank()) {
            query.addCriteria(new Criteria().orOperator(
                    Criteria.where("companyName")
                            .regex(spec.searchPattern()),
                    Criteria.where("subdomain")
                            .regex(spec.searchPattern()),
                    Criteria.where("_id").regex(spec.searchPattern())));
        }
        if (status != null && !status.isBlank()) {
            switch (status.trim().toLowerCase(Locale.ROOT)) {
                case "active" -> query.addCriteria(
                        Criteria.where("tenantActive").is(true));
                case "inactive" -> query.addCriteria(new Criteria()
                        .andOperator(
                                Criteria.where("tenantActive").is(false),
                                Criteria.where("activatedAt").ne(null)));
                case "pending" -> query.addCriteria(new Criteria()
                        .andOperator(
                                Criteria.where("tenantActive").is(false),
                                Criteria.where("activatedAt").is(null)));
                default -> throw ApiException.badRequest(
                        "Unsupported tenant status filter");
            }
        }
        return reactivePageService.find(query, spec, TenantSettings.class)
                .map(result -> result.map(TenantSettingsResponse::from))
                .map(ApiResponse::success);
    }

    @PostMapping(
            value = "/tenants",
            consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<ApiResponse<TenantSettingsResponse>> createTenant(
            @RequestPart("companyName") org.springframework.http.codec.multipart.FormFieldPart companyNamePart,
            @RequestPart("subdomain") org.springframework.http.codec.multipart.FormFieldPart subdomainPart,
            @RequestPart("themeColor") org.springframework.http.codec.multipart.FormFieldPart themeColorPart,
            @RequestPart("file") org.springframework.http.codec.multipart.FilePart filePart,
            @AuthenticationPrincipal String creatorAdminId) {
        String companyName = TenantBrandingPolicy.requireCompanyName(
                companyNamePart.value());
        String subdomain = TenantBrandingPolicy.requireSubdomain(
                subdomainPart.value());
        String themeColor = TenantBrandingPolicy.requireThemeColor(
                themeColorPart.value());
        String tenantId = UUID.randomUUID().toString();

        return requirePlatformAdmin(creatorAdminId)
                .then(tenantSettingsRepository.existsBySubdomain(subdomain))
                .flatMap(exists -> exists
                        ? Mono.error(ApiException.conflict(
                                "Subdomain is already assigned to another tenant"))
                        : Mono.empty())
                .then(saveNewTenantLogo(tenantId, filePart))
                .flatMap(logoKey -> {
                    LocalDateTime now = LocalDateTime.now();
                    TenantSettings settings = TenantSettings.builder()
                            .id(tenantId)
                            .subdomain(subdomain)
                            .companyName(companyName)
                            .companyLogoKey(logoKey)
                            .themeColor(themeColor)
                            .numberOfAdmins(0)
                            .tenantActive(false)
                            .createdAt(now)
                            .updatedAt(now)
                            .build();
                    return tenantSettingsRepository.save(settings);
                })
                .map(saved -> ApiResponse.success(
                        "Tenant created",
                        TenantSettingsResponse.from(saved)));
    }

    @PutMapping(
            value = "/tenants/{tenantId}",
            consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ApiResponse<TenantSettingsResponse>> updateTenant(
            @PathVariable String tenantId,
            @RequestPart("companyName") org.springframework.http.codec.multipart.FormFieldPart companyNamePart,
            @RequestPart("subdomain") org.springframework.http.codec.multipart.FormFieldPart subdomainPart,
            @RequestPart("themeColor") org.springframework.http.codec.multipart.FormFieldPart themeColorPart,
            @RequestPart(value = "file", required = false) org.springframework.http.codec.multipart.FilePart filePart) {
        String companyName = TenantBrandingPolicy.requireCompanyName(
                companyNamePart.value());
        String subdomain = TenantBrandingPolicy.requireSubdomain(
                subdomainPart.value());
        String themeColor = TenantBrandingPolicy.requireThemeColor(
                themeColorPart.value());

        return requireTenantSettings(tenantId)
                .flatMap(settings -> {
                    Mono<Void> requireAvailableSubdomain =
                            subdomain.equals(settings.getSubdomain())
                                    ? Mono.empty()
                                    : tenantSettingsRepository
                                            .existsBySubdomain(subdomain)
                                            .flatMap(exists -> exists
                                                    ? Mono.error(
                                                            ApiException.conflict(
                                                                    "Subdomain is already assigned to another tenant"))
                                                    : Mono.empty());
                    return requireAvailableSubdomain.thenReturn(settings);
                })
                .flatMap(settings -> {
                    if (!hasStoredLogo(settings) && filePart == null) {
                        return Mono.error(ApiException.badRequest(
                                "Company logo is required"));
                    }
                    settings.setSubdomain(subdomain);
                    settings.setCompanyName(companyName);
                    settings.setThemeColor(themeColor);
                    settings.setUpdatedAt(LocalDateTime.now());
                    return filePart == null
                            ? Mono.just(settings)
                            : saveLogo(settings, filePart);
                })
                .flatMap(tenantSettingsRepository::save)
                .map(saved -> ApiResponse.success(
                        "Tenant updated",
                        TenantSettingsResponse.from(saved)));
    }

    // ─── TENANT ADMIN ENDPOINTS ───────────────────────────────────────────────────

    @GetMapping("/tenant-admins")
    public Mono<ApiResponse<PageResponse<TenantAdminResponse>>> listTenantAdmins(
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "20") Integer size,
            @RequestParam(defaultValue = "") String search,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDirection,
            @RequestParam(required = false) Boolean emailVerified,
            @RequestParam(required = false) String tenantId) {
        PageSpec spec = PageSpec.of(
                page,
                size,
                search,
                sortBy,
                sortDirection,
                Map.of(
                        "name", "name",
                        "email", "email",
                        "phone", "phone",
                        "tenantId", "tenantId",
                        "createdAt", "createdAt"),
                "createdAt",
                Sort.Direction.DESC);
        Query query = new Query(Criteria.where("active").is(1));
        if (!spec.search().isBlank()) {
            query.addCriteria(new Criteria().orOperator(
                    Criteria.where("name").regex(spec.searchPattern()),
                    Criteria.where("email").regex(spec.searchPattern()),
                    Criteria.where("phone").regex(spec.searchPattern()),
                    Criteria.where("tenantId").regex(spec.searchPattern())));
        }
        if (emailVerified != null) {
            query.addCriteria(Criteria.where("emailVerified")
                    .is(emailVerified));
        }
        if (tenantId != null && !tenantId.isBlank()) {
            query.addCriteria(Criteria.where("tenantId")
                    .is(tenantId.trim()));
        }
        return reactivePageService.find(query, spec, TenantUser.class)
                .flatMap(result -> Flux.fromIterable(result.items())
                        .concatMap(this::tenantAdminResponse)
                        .collectList()
                        .map(result::withItems))
                .map(ApiResponse::success);
    }

    @PostMapping(value = "/tenant-admins", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<ApiResponse<TenantAdminResponse>> createTenantAdmin(
            @RequestPart("name") org.springframework.http.codec.multipart.FormFieldPart namePart,
            @RequestPart("email") org.springframework.http.codec.multipart.FormFieldPart emailPart,
            @RequestPart("phone") org.springframework.http.codec.multipart.FormFieldPart phonePart,
            @RequestPart("tenantId") org.springframework.http.codec.multipart.FormFieldPart tenantIdPart,
            @AuthenticationPrincipal String creatorAdminId) {

        String name = requiredText(namePart.value(), "Tenant admin name", 120);
        String email = requiredEmail(emailPart.value());
        String phone = requiredPhone(phonePart.value());
        String tenantId = requiredText(
                tenantIdPart.value(),
                "Tenant",
                160);

        return requirePlatformAdmin(creatorAdminId)
                .then(requireTenantSettings(tenantId))
                .flatMap(settings -> tenantUserRepository
                        .existsByEmailAndTenantIdAndActive(
                                email,
                                settings.getId(),
                                1)
                        .flatMap(exists -> {
                            if (exists) {
                                return Mono.error(ApiException.conflict(
                                        "Email already registered"));
                            }
                            String tenantAdminId =
                                    UUID.randomUUID().toString();
                            String resetToken = jwtService.generateOnboardingToken(
                                    tenantAdminId,
                                    email,
                                    settings.getId());
                            LocalDateTime now = LocalDateTime.now();
                            TenantUser user = TenantUser.builder()
                                    .id(tenantAdminId)
                                    .tenantId(settings.getId())
                                    .name(name)
                                    .email(email)
                                    .phone(phone)
                                    .createdBy(creatorAdminId)
                                    .role(UserRole.TENANT_ADMIN)
                                    .emailVerified(false)
                                    .createdAt(now)
                                    .updatedAt(now)
                                    .build();
                            return tenantUserRepository.save(user)
                                    .flatMap(savedUser ->
                                            tenantUserRepository
                                                    .countByTenantIdAndActive(
                                                            settings.getId(),
                                                            1)
                                                    .flatMap(activeAdminCount -> {
                                                        settings.setNumberOfAdmins(
                                                                Math.toIntExact(
                                                                        activeAdminCount));
                                                        settings.setUpdatedAt(
                                                                LocalDateTime.now());
                                                        return tenantSettingsRepository
                                                                .save(settings);
                                                    })
                                                    .flatMap(savedSettings ->
                                                                    otpService
                                                                            .sendTenantOnboardingEmail(
                                                                                    email,
                                                                                    resetToken,
                                                                                    savedSettings)
                                                                    .thenReturn(
                                                                            TenantAdminResponse.from(
                                                                                    savedUser,
                                                                                    savedSettings))));
                        }))
                .map(saved -> ApiResponse.success(
                        "Tenant Admin created successfully",
                        saved));
    }

    @PutMapping(value = "/tenant-admins/{id}", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ApiResponse<TenantAdminResponse>> updateTenantAdmin(
            @PathVariable String id,
            @RequestPart("name") org.springframework.http.codec.multipart.FormFieldPart namePart,
            @RequestPart("email") org.springframework.http.codec.multipart.FormFieldPart emailPart,
            @RequestPart("phone") org.springframework.http.codec.multipart.FormFieldPart phonePart,
            @RequestPart("tenantId") org.springframework.http.codec.multipart.FormFieldPart tenantIdPart) {

        String name = requiredText(namePart.value(), "Tenant admin name", 120);
        String email = requiredEmail(emailPart.value());
        String phone = requiredPhone(phonePart.value());
        String destinationTenantId = requiredText(
                tenantIdPart.value(),
                "Tenant",
                160);

        return tenantUserRepository.findById(id)
                .switchIfEmpty(Mono.error(ApiException.notFound("Tenant Admin not found")))
                .flatMap(tenantAdmin -> Mono.zip(
                                requireTenantSettings(
                                        tenantAdmin.getTenantId()),
                                requireTenantSettings(
                                        destinationTenantId))
                        .flatMap(tenantContext -> {
                            TenantSettings sourceSettings =
                                    tenantContext.getT1();
                            TenantSettings destinationSettings =
                                    tenantContext.getT2();
                            boolean tenantChanged =
                                    !sourceSettings.getId().equals(
                                            destinationSettings.getId());
                            String previousTenantReference =
                                    tenantAdmin.getTenantId();
                            tenantAdmin.setName(name);
                            tenantAdmin.setPhone(phone);
                            tenantAdmin.setTenantId(
                                    destinationSettings.getId());
                            tenantAdmin.setUpdatedAt(LocalDateTime.now());

                            Mono<TenantUser> userUpdate =
                                    Mono.just(tenantAdmin);
                            if (!email.equals(tenantAdmin.getEmail())) {
                                userUpdate = tenantUserRepository
                                        .existsByEmailAndTenantIdAndActive(
                                                email,
                                                destinationSettings.getId(),
                                                1)
                                        .flatMap(exists -> {
                                            if (exists) {
                                                return Mono.error(
                                                        ApiException.conflict(
                                                                "Email already in use"));
                                            }
                                            tenantAdmin.setEmail(email);
                                            return Mono.just(tenantAdmin);
                                        });
                            }
                            Mono<Void> canonicalizeSource =
                                    sourceSettings.getId().equals(
                                            previousTenantReference)
                                            ? Mono.empty()
                                            : canonicalizeTenantReferences(
                                                    previousTenantReference,
                                                    sourceSettings.getId());
                            return canonicalizeSource.then(userUpdate)
                                    .flatMap(tenantUserRepository::save)
                                    .flatMap(savedUser -> {
                                        if (!tenantChanged) {
                                            return Mono.just(
                                                    TenantAdminResponse.from(
                                                            savedUser,
                                                            destinationSettings));
                                        }
                                        return reconcileTenantLifecycle(
                                                        sourceSettings)
                                                .then(reconcileTenantLifecycle(
                                                        destinationSettings))
                                                .map(savedDestination ->
                                                        TenantAdminResponse.from(
                                                                savedUser,
                                                                savedDestination));
                                    });
                        }))
                .map(saved -> ApiResponse.success(
                        "Tenant Admin updated",
                        saved));
    }

    @PatchMapping("/tenants/{tenantId}/status")
    public Mono<ApiResponse<TenantStatusResponse>> updateTenantStatus(
            @PathVariable String tenantId,
            @Valid @RequestBody UpdateTenantStatusRequest request) {
        return tenantSettingsRepository.findById(tenantId)
                .switchIfEmpty(Mono.error(ApiException.notFound(
                        "Tenant settings not found")))
                .flatMap(settings -> tenantUserRepository
                        .countByTenantIdAndActive(tenantId, 1)
                        .flatMap(activeAdminCount -> {
                            int numberOfAdmins = Math.toIntExact(
                                    activeAdminCount);
                            if (request.active()
                                    && numberOfAdmins == 0) {
                                return Mono.error(ApiException.conflict(
                                        "A tenant without an active administrator cannot be activated"));
                            }
                            settings.setNumberOfAdmins(numberOfAdmins);
                            settings.setTenantActive(request.active());
                            LocalDateTime now = LocalDateTime.now();
                            if (settings.getActivatedAt() == null) {
                                settings.setActivatedAt(now);
                            }
                            settings.setUpdatedAt(now);
                            return tenantSettingsRepository.save(settings);
                        }))
                .map(settings -> ApiResponse.success(
                        settings.isTenantActive()
                                ? "Tenant activated"
                                : "Tenant deactivated",
                        TenantStatusResponse.from(settings)));
    }

    @DeleteMapping("/tenant-admins/{id}")
    public Mono<ApiResponse<TenantStatusResponse>> deactivateTenantAdmin(
            @PathVariable String id) {
        return tenantUserRepository.findById(id)
                .switchIfEmpty(Mono.error(ApiException.notFound(
                        "Tenant Admin not found")))
                .flatMap(tenantAdmin -> requireTenantSettings(
                                tenantAdmin.getTenantId())
                        .flatMap(settings -> {
                            tenantAdmin.setActive(0);
                            tenantAdmin.setEmail(
                                    tenantAdmin.getEmail()
                                            + "_deactivated_"
                                            + System.currentTimeMillis());
                            tenantAdmin.setUpdatedAt(LocalDateTime.now());
                            return tenantUserRepository.save(tenantAdmin)
                                    .then(tenantUserRepository
                                            .countByTenantIdAndActive(
                                                    tenantAdmin.getTenantId(),
                                                    1))
                                    .flatMap(activeAdminCount -> {
                                        int numberOfAdmins = Math.toIntExact(
                                                activeAdminCount);
                                        settings.setNumberOfAdmins(
                                                numberOfAdmins);
                                        if (numberOfAdmins == 0) {
                                            settings.setTenantActive(false);
                                        }
                                        settings.setUpdatedAt(
                                                LocalDateTime.now());
                                        return tenantSettingsRepository
                                                .save(settings);
                                    });
                        }))
                .map(settings -> ApiResponse.success(
                        settings.getNumberOfAdmins() == 0
                                ? "Last tenant administrator removed; tenant deactivated"
                                : "Tenant administrator removed",
                        TenantStatusResponse.from(settings)));
    }

    private Mono<TenantAdminResponse> tenantAdminResponse(
            TenantUser tenantAdmin) {
        return requireTenantSettings(tenantAdmin.getTenantId())
                .flatMap(settings -> {
                    String previousTenantId = tenantAdmin.getTenantId();
                    if (settings.getId().equals(previousTenantId)) {
                        return reconcileTenantLifecycle(settings)
                                .map(currentSettings ->
                                        TenantAdminResponse.from(
                                                tenantAdmin,
                                                currentSettings));
                    }
                    return canonicalizeTenantReferences(
                                    previousTenantId,
                                    settings.getId())
                            .then(reconcileTenantLifecycle(settings))
                            .then(tenantUserRepository.findById(
                                    tenantAdmin.getId()))
                            .defaultIfEmpty(tenantAdmin)
                            .map(canonicalAdmin ->
                                    TenantAdminResponse.from(
                                            canonicalAdmin,
                                            settings));
                });
    }

    private Mono<TenantSettings> requireTenantSettings(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return Mono.error(ApiException.conflict(
                    "Tenant administrator is not assigned to a tenant"));
        }
        return findTenantSettings(tenantId)
                .switchIfEmpty(Mono.error(ApiException.conflict(
                        "Tenant settings are unavailable")));
    }

    private Mono<TenantSettings> findTenantSettings(String tenantId) {
        return tenantSettingsRepository.findById(tenantId)
                .switchIfEmpty(Mono.defer(() ->
                        tenantSettingsRepository
                                .findFirstByLegacyTenantId(tenantId)));
    }

    private Mono<Void> canonicalizeTenantReferences(
            String previousTenantId,
            String canonicalTenantId) {
        if (canonicalTenantId.equals(previousTenantId)) {
            return Mono.empty();
        }
        Mono<Void> tenantAdmins = tenantUserRepository
                .findAllByTenantId(previousTenantId)
                .concatMap(user -> {
                    user.setTenantId(canonicalTenantId);
                    user.setUpdatedAt(LocalDateTime.now());
                    return tenantUserRepository.save(user);
                })
                .then();
        Mono<Void> recruiters = recruiterUserRepository
                .findAllByTenantId(previousTenantId)
                .concatMap(user -> {
                    user.setTenantId(canonicalTenantId);
                    user.setUpdatedAt(LocalDateTime.now());
                    return recruiterUserRepository.save(user);
                })
                .then();
        return Mono.when(tenantAdmins, recruiters);
    }

    private Mono<TenantSettings> reconcileTenantLifecycle(
            TenantSettings settings) {
        String tenantId = settings.getId();
        return Mono.zip(
                        tenantUserRepository.countByTenantIdAndActive(
                                tenantId,
                                1),
                        tenantUserRepository
                                .existsByTenantIdAndActiveAndEmailVerified(
                                        tenantId,
                                        1,
                                        true))
                .flatMap(state -> {
                    int activeAdminCount = Math.toIntExact(state.getT1());
                    boolean hasVerifiedAdmin = state.getT2();
                    boolean changed =
                            settings.getNumberOfAdmins()
                                    != activeAdminCount;
                    settings.setNumberOfAdmins(activeAdminCount);
                    if (activeAdminCount == 0
                            && settings.isTenantActive()) {
                        settings.setTenantActive(false);
                        changed = true;
                    } else if (activeAdminCount > 0
                            && hasVerifiedAdmin
                            && !settings.isTenantActive()
                            && settings.getActivatedAt() == null) {
                        settings.setTenantActive(true);
                        settings.setActivatedAt(LocalDateTime.now());
                        changed = true;
                    }
                    if (!changed) {
                        return Mono.just(settings);
                    }
                    settings.setUpdatedAt(LocalDateTime.now());
                    return tenantSettingsRepository.save(settings);
                });
    }

    private Mono<AdminUser> requirePlatformAdmin(String adminId) {
        return adminUserRepository.findById(adminId)
                .filter(admin -> admin.getActive() == 1)
                .switchIfEmpty(Mono.error(ApiException.unauthorized(
                        "Active admin account required")));
    }

    private Mono<String> saveNewTenantLogo(
            String tenantId,
            org.springframework.http.codec.multipart.FilePart filePart) {
        String originalFilename = filePart.filename();
        String extension = originalFilename.contains(".")
                ? originalFilename.substring(
                        originalFilename.lastIndexOf("."))
                : "";
        return r2StorageService.saveLogo(
                tenantId,
                filePart,
                extension);
    }

    private Mono<TenantSettings> saveLogo(
            TenantSettings settings,
            org.springframework.http.codec.multipart.FilePart filePart) {
        String originalFilename = filePart.filename();
        String extension = originalFilename.contains(".")
                ? originalFilename.substring(
                        originalFilename.lastIndexOf("."))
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

    private static String requiredEmail(String value) {
        String email = requiredText(value, "Email", 254)
                .toLowerCase(Locale.ROOT);
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            throw ApiException.badRequest("Enter a valid email address");
        }
        return email;
    }

    private static String requiredPhone(String value) {
        String phone = requiredText(value, "Phone", 30);
        if (!PHONE_PATTERN.matcher(phone).matches()) {
            throw ApiException.badRequest("Enter a valid phone number");
        }
        return phone;
    }

    private static String requiredText(
            String value,
            String fieldName,
            int maxLength) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty()) {
            throw ApiException.badRequest(fieldName + " is required");
        }
        if (normalized.length() > maxLength) {
            throw ApiException.badRequest(
                    fieldName + " is too long");
        }
        return normalized;
    }

    public record UpdateTenantStatusRequest(
            @NotNull(message = "Tenant active state is required")
            Boolean active) {}

    public record TenantStatusResponse(
            String tenantId,
            int numberOfAdmins,
            boolean tenantActive) {
        private static TenantStatusResponse from(
                TenantSettings settings) {
            return new TenantStatusResponse(
                    settings.getId(),
                    settings.getNumberOfAdmins(),
                    settings.isTenantActive());
        }
    }
}
