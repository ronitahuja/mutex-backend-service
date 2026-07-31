package com.mutex.admin;

import com.mutex.auth.model.TenantUser;
import com.mutex.auth.model.RecruiterUser;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.repository.TenantUserRepository;
import com.mutex.auth.service.JwtService;
import com.mutex.auth.service.OtpService;
import com.mutex.auth.service.PublicAuthRateLimitService;
import com.mutex.common.exception.ApiException;
import com.mutex.common.dto.PageResponse;
import com.mutex.common.pagination.ReactivePageService;
import com.mutex.storage.R2StorageService;
import com.mutex.tenant.controller.TenantAdminController;
import com.mutex.tenant.dto.TenantAdminResponse;
import com.mutex.tenant.model.TenantSettings;
import com.mutex.tenant.repository.TenantSettingsRepository;
import com.mutex.tenant.service.TenantRequestResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.http.codec.multipart.FormFieldPart;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import com.mutex.auth.security.TenantRequestScope;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AccountCreatorAuditTest {
    private static final String CREATOR_ID = "admin-creator-id";

    @Mock
    private AdminUserRepository adminUserRepository;
    @Mock
    private TenantUserRepository tenantUserRepository;
    @Mock
    private TenantSettingsRepository tenantSettingsRepository;
    @Mock
    private RecruiterUserRepository recruiterUserRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private JwtService jwtService;
    @Mock
    private OtpService otpService;
    @Mock
    private PublicAuthRateLimitService publicAuthRateLimitService;
    @Mock
    private R2StorageService r2StorageService;
    @Mock
    private ReactivePageService reactivePageService;
    @Mock
    private TenantRequestResolver tenantRequestResolver;
    @Mock
    private FormFieldPart namePart;
    @Mock
    private FormFieldPart emailPart;
    @Mock
    private FormFieldPart phonePart;
    @Mock
    private FormFieldPart tenantIdPart;
    @Mock
    private FormFieldPart companyNamePart;
    @Mock
    private FormFieldPart subdomainPart;
    @Mock
    private FormFieldPart themeColorPart;
    @Mock
    private FilePart logoPart;

    private AdminAuthController adminAuthController;
    private AdminController adminController;
    private TenantAdminController tenantAdminController;

    @BeforeEach
    void setUp() {
        adminAuthController = new AdminAuthController(
                adminUserRepository,
                passwordEncoder,
                jwtService,
                reactivePageService,
                publicAuthRateLimitService);
        adminController = new AdminController(
                adminUserRepository,
                tenantUserRepository,
                recruiterUserRepository,
                tenantSettingsRepository,
                r2StorageService,
                otpService,
                jwtService,
                reactivePageService);
        tenantAdminController = new TenantAdminController(
                tenantUserRepository,
                recruiterUserRepository,
                tenantSettingsRepository,
                passwordEncoder,
                jwtService,
                otpService,
                publicAuthRateLimitService,
                r2StorageService,
                reactivePageService,
                tenantRequestResolver);
        org.mockito.Mockito.lenient()
                .when(publicAuthRateLimitService.checkOnboarding(
                        anyString(),
                        anyString()))
                .thenReturn(Mono.empty());
    }

    @Test
    void newAdminStoresTheCreatorAdminId() {
        AdminUser creator = AdminUser.builder()
                .id(CREATOR_ID)
                .email("creator@example.com")
                .build();
        when(adminUserRepository.findById(CREATOR_ID))
                .thenReturn(Mono.just(creator));
        when(adminUserRepository.findByEmail(
                "new-admin@example.com"))
                .thenReturn(Mono.empty());
        when(passwordEncoder.encode("password"))
                .thenReturn("encoded");
        when(adminUserRepository.save(any(AdminUser.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));

        StepVerifier.create(adminAuthController.addAdmin(
                        new AdminAuthController.CreateAdminRequest(
                                "new-admin@example.com",
                                "password",
                                "New Admin"),
                        CREATOR_ID))
                .assertNext(response -> assertEquals(
                        CREATOR_ID,
                        response.getData().getCreatedBy()))
                .verifyComplete();
    }

    @Test
    void platformAdminCreatesAnIndependentPendingTenant() {
        when(companyNamePart.value()).thenReturn("Mutex Tenant");
        when(subdomainPart.value()).thenReturn("mutex-tenant");
        when(themeColorPart.value()).thenReturn("#2563EB");
        when(logoPart.filename()).thenReturn("logo.png");
        when(adminUserRepository.findById(CREATOR_ID))
                .thenReturn(Mono.just(AdminUser.builder()
                        .id(CREATOR_ID)
                        .build()));
        when(r2StorageService.saveLogo(
                anyString(),
                eq(logoPart),
                eq(".png")))
                .thenReturn(Mono.just("logos/tenant.png"));
        when(tenantSettingsRepository.existsBySubdomain("mutex-tenant"))
                .thenReturn(Mono.just(false));
        when(tenantSettingsRepository.save(any(TenantSettings.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));

        StepVerifier.create(adminController.createTenant(
                        companyNamePart,
                        subdomainPart,
                        themeColorPart,
                        logoPart,
                        CREATOR_ID))
                .assertNext(response -> {
                    assertEquals(
                            "#2563EB",
                            response.getData().themeColor());
                    assertEquals(
                            "Mutex Tenant",
                            response.getData().companyName());
                    assertEquals(
                            0,
                            response.getData().numberOfAdmins());
                    assertEquals(
                            false,
                            response.getData().tenantActive());
                    org.junit.jupiter.api.Assertions.assertFalse(
                            response.getData().id().isBlank());
                })
                .verifyComplete();

        verify(tenantUserRepository, never())
                .save(any(TenantUser.class));
    }

    @Test
    void existingTenantSettingsDocumentIsListedByMongoId() {
        TenantSettings settings = TenantSettings.builder()
                .id("existing-tenant-id")
                .companyName("Existing Tenant")
                .companyLogoKey("logos/existing.png")
                .themeColor("#2563EB")
                .build();
        when(reactivePageService.find(
                any(),
                any(),
                eq(TenantSettings.class)))
                .thenReturn(Mono.just(PageResponse.of(
                        List.of(settings),
                        0,
                        20,
                        1)));

        StepVerifier.create(adminController.listTenants(
                        0,
                        20,
                        "",
                        "companyName",
                        "asc",
                        null))
                .assertNext(response -> {
                    assertEquals(
                            "existing-tenant-id",
                            response.getData().items().getFirst().id());
                    assertEquals(
                            "Existing Tenant",
                            response.getData().items().getFirst().companyName());
                })
                .verifyComplete();
    }

    @Test
    void legacyTenantReferencesAreCanonicalizedWhenAdminsAreListed() {
        TenantUser legacyAdmin = TenantUser.builder()
                .id("tenant-admin-1")
                .tenantId("legacy-tenant-id")
                .name("Tenant Owner")
                .email("tenant@example.com")
                .phone("1234567890")
                .role(com.mutex.auth.model.UserRole.TENANT_ADMIN)
                .emailVerified(true)
                .build();
        RecruiterUser legacyRecruiter = RecruiterUser.builder()
                .id("recruiter-1")
                .tenantId("legacy-tenant-id")
                .companyEmail("recruiter@example.com")
                .build();
        TenantSettings settings = TenantSettings.builder()
                .id("canonical-settings-id")
                .companyName("Existing Tenant")
                .companyLogoKey("logos/existing.png")
                .themeColor("#2563EB")
                .build();
        when(reactivePageService.find(
                any(),
                any(),
                eq(TenantUser.class)))
                .thenReturn(Mono.just(PageResponse.of(
                        List.of(legacyAdmin),
                        0,
                        20,
                        1)));
        when(tenantSettingsRepository.findById("legacy-tenant-id"))
                .thenReturn(Mono.empty());
        when(tenantSettingsRepository.findFirstByLegacyTenantId(
                "legacy-tenant-id"))
                .thenReturn(Mono.just(settings));
        when(tenantUserRepository.findAllByTenantId(
                "legacy-tenant-id"))
                .thenReturn(Flux.just(legacyAdmin));
        when(recruiterUserRepository.findAllByTenantId(
                "legacy-tenant-id"))
                .thenReturn(Flux.just(legacyRecruiter));
        when(tenantUserRepository.save(any(TenantUser.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));
        when(recruiterUserRepository.save(any(RecruiterUser.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));
        when(tenantUserRepository.findById("tenant-admin-1"))
                .thenReturn(Mono.just(legacyAdmin));
        when(tenantUserRepository.countByTenantIdAndActive(
                "canonical-settings-id",
                1))
                .thenReturn(Mono.just(1L));
        when(tenantUserRepository
                .existsByTenantIdAndActiveAndEmailVerified(
                        "canonical-settings-id",
                        1,
                        true))
                .thenReturn(Mono.just(true));
        when(tenantSettingsRepository.save(any(TenantSettings.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));

        StepVerifier.create(adminController.listTenantAdmins(
                        0,
                        20,
                        "",
                        "createdAt",
                        "desc",
                        null,
                        null))
                .assertNext(response -> {
                    assertEquals(
                            "canonical-settings-id",
                            response.getData().items().getFirst().tenantId());
                    assertEquals(
                            "Existing Tenant",
                            response.getData().items().getFirst().companyName());
                    assertEquals(
                            true,
                            response.getData().items().getFirst().tenantActive());
                })
                .verifyComplete();

        assertEquals(
                "canonical-settings-id",
                legacyRecruiter.getTenantId());
        verify(recruiterUserRepository)
                .save(legacyRecruiter);
    }

    @Test
    void newTenantAdminUsesTheSelectedTenantAndStoresCreator() {
        TenantSettings settings = TenantSettings.builder()
                .id("tenant-1")
                .subdomain("tenant")
                .companyName("Mutex Tenant")
                .companyLogoKey("logos/tenant.png")
                .themeColor("#2563EB")
                .numberOfAdmins(0)
                .tenantActive(false)
                .build();
        when(namePart.value()).thenReturn("Tenant Owner");
        when(emailPart.value()).thenReturn("tenant@example.com");
        when(phonePart.value()).thenReturn("1234567890");
        when(tenantIdPart.value()).thenReturn("tenant-1");
        when(adminUserRepository.findById(CREATOR_ID))
                .thenReturn(Mono.just(AdminUser.builder()
                        .id(CREATOR_ID)
                        .build()));
        when(tenantSettingsRepository.findById("tenant-1"))
                .thenReturn(Mono.just(settings));
        when(tenantUserRepository.existsByEmailAndTenantIdAndActive(
                "tenant@example.com",
                "tenant-1",
                1))
                .thenReturn(Mono.just(false));
        when(jwtService.generateOnboardingToken(
                anyString(),
                eq("tenant@example.com"),
                eq("tenant-1")))
                .thenReturn("onboarding-token");
        when(tenantUserRepository.save(any(TenantUser.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));
        when(tenantUserRepository.countByTenantIdAndActive(
                "tenant-1",
                1))
                .thenReturn(Mono.just(1L));
        when(tenantSettingsRepository.save(any(TenantSettings.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));
        when(otpService.sendTenantOnboardingEmail(
                eq("tenant@example.com"),
                eq("onboarding-token"),
                any(TenantSettings.class)))
                .thenReturn(Mono.empty());

        StepVerifier.create(adminController.createTenantAdmin(
                        namePart,
                        emailPart,
                        phonePart,
                        tenantIdPart,
                        CREATOR_ID))
                .assertNext(response -> {
                    assertEquals(
                            CREATOR_ID,
                            response.getData().createdBy());
                    assertEquals(
                            "tenant-1",
                            response.getData().tenantId());
                    assertEquals(
                            "Mutex Tenant",
                            response.getData().companyName());
                    assertEquals(
                            1,
                            response.getData().numberOfAdmins());
                })
                .verifyComplete();
    }

    @Test
    void tenantAdminCannotCreateAnOrganizationImplicitly() {
        when(namePart.value()).thenReturn("Tenant Owner");
        when(emailPart.value()).thenReturn("tenant@example.com");
        when(phonePart.value()).thenReturn("1234567890");
        when(tenantIdPart.value()).thenReturn("missing-tenant");
        when(adminUserRepository.findById(CREATOR_ID))
                .thenReturn(Mono.just(AdminUser.builder()
                        .id(CREATOR_ID)
                        .build()));
        when(tenantSettingsRepository.findById("missing-tenant"))
                .thenReturn(Mono.empty());
        when(tenantSettingsRepository.findFirstByLegacyTenantId(
                "missing-tenant"))
                .thenReturn(Mono.empty());

        StepVerifier.create(adminController.createTenantAdmin(
                        namePart,
                        emailPart,
                        phonePart,
                        tenantIdPart,
                        CREATOR_ID))
                .expectErrorSatisfies(error -> assertEquals(
                        org.springframework.http.HttpStatus.CONFLICT,
                        ((ApiException) error).getStatus()))
                .verify();

        verify(tenantUserRepository, never())
                .save(any(TenantUser.class));
    }

    @Test
    void tenantAdminUpdateDoesNotChangeSharedTenantSettings() {
        TenantUser tenant = TenantUser.builder()
                .id("tenant-id")
                .tenantId("tenant-1")
                .name("Original Owner")
                .email("tenant@example.com")
                .phone("1234567890")
                .build();
        TenantSettings settings = TenantSettings.builder()
                .id("tenant-1")
                .companyName("Original Company")
                .companyLogoKey("logos/tenant-id.png")
                .themeColor(TenantSettings.DEFAULT_THEME_COLOR)
                .build();
        when(namePart.value()).thenReturn("Updated Owner");
        when(emailPart.value()).thenReturn("tenant@example.com");
        when(phonePart.value()).thenReturn("+91 98765 43210");
        when(tenantIdPart.value()).thenReturn("tenant-1");
        when(tenantUserRepository.findById("tenant-id"))
                .thenReturn(Mono.just(tenant));
        when(tenantSettingsRepository.findById("tenant-1"))
                .thenReturn(Mono.just(settings));
        when(tenantUserRepository.save(any(TenantUser.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));

        StepVerifier.create(adminController.updateTenantAdmin(
                        "tenant-id",
                        namePart,
                        emailPart,
                        phonePart,
                        tenantIdPart))
                .assertNext(response -> {
                    assertEquals(
                            "logos/tenant-id.png",
                            response.getData().companyLogoKey());
                    assertEquals(
                            TenantSettings.DEFAULT_THEME_COLOR,
                            response.getData().themeColor());
                    assertEquals(
                            "Original Company",
                            response.getData().companyName());
                    assertEquals(
                            "Updated Owner",
                            response.getData().name());
                })
                .verifyComplete();

        verify(tenantSettingsRepository, never())
                .save(any(TenantSettings.class));
    }

    @Test
    void tenantAdminCanBeReassignedToAnExistingTenant() {
        TenantUser tenantAdmin = TenantUser.builder()
                .id("tenant-admin-id")
                .tenantId("source-tenant")
                .name("Tenant Owner")
                .email("tenant@example.com")
                .phone("1234567890")
                .emailVerified(true)
                .build();
        TenantSettings source = TenantSettings.builder()
                .id("source-tenant")
                .companyName("Source Tenant")
                .numberOfAdmins(1)
                .tenantActive(true)
                .build();
        TenantSettings destination = TenantSettings.builder()
                .id("destination-tenant")
                .companyName("Destination Tenant")
                .numberOfAdmins(0)
                .tenantActive(false)
                .build();
        when(namePart.value()).thenReturn("Tenant Owner");
        when(emailPart.value()).thenReturn("tenant@example.com");
        when(phonePart.value()).thenReturn("1234567890");
        when(tenantIdPart.value()).thenReturn("destination-tenant");
        when(tenantUserRepository.findById("tenant-admin-id"))
                .thenReturn(Mono.just(tenantAdmin));
        when(tenantSettingsRepository.findById("source-tenant"))
                .thenReturn(Mono.just(source));
        when(tenantSettingsRepository.findById("destination-tenant"))
                .thenReturn(Mono.just(destination));
        when(tenantUserRepository.save(any(TenantUser.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));
        when(tenantUserRepository.countByTenantIdAndActive(
                "source-tenant",
                1))
                .thenReturn(Mono.just(0L));
        when(tenantUserRepository.countByTenantIdAndActive(
                "destination-tenant",
                1))
                .thenReturn(Mono.just(1L));
        when(tenantUserRepository
                .existsByTenantIdAndActiveAndEmailVerified(
                        "source-tenant",
                        1,
                        true))
                .thenReturn(Mono.just(false));
        when(tenantUserRepository
                .existsByTenantIdAndActiveAndEmailVerified(
                        "destination-tenant",
                        1,
                        true))
                .thenReturn(Mono.just(true));
        when(tenantSettingsRepository.save(any(TenantSettings.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));

        StepVerifier.create(adminController.updateTenantAdmin(
                        "tenant-admin-id",
                        namePart,
                        emailPart,
                        phonePart,
                        tenantIdPart))
                .assertNext(response -> {
                    assertEquals(
                            "destination-tenant",
                            response.getData().tenantId());
                    assertEquals(
                            "Destination Tenant",
                            response.getData().companyName());
                    assertEquals(true, response.getData().tenantActive());
                })
                .verifyComplete();

        assertEquals(false, source.isTenantActive());
        assertEquals(0, source.getNumberOfAdmins());
        assertEquals(true, destination.isTenantActive());
        assertEquals(1, destination.getNumberOfAdmins());
    }

    @Test
    void unsupportedTenantThemeIsRejectedBeforePersistence() {
        when(companyNamePart.value()).thenReturn("Mutex Tenant");
        when(subdomainPart.value()).thenReturn("mutex-tenant");
        when(themeColorPart.value()).thenReturn("#000000");

        ApiException error = assertThrows(
                ApiException.class,
                () -> adminController.createTenant(
                        companyNamePart,
                        subdomainPart,
                        themeColorPart,
                        logoPart,
                        CREATOR_ID));

        assertEquals(
                org.springframework.http.HttpStatus.BAD_REQUEST,
                error.getStatus());
        verify(tenantUserRepository, never())
                .save(any(TenantUser.class));
    }

    @Test
    void tenantAdminNameIsRequiredBeforePersistence() {
        when(namePart.value()).thenReturn(" ");

        ApiException error = assertThrows(
                ApiException.class,
                () -> adminController.createTenantAdmin(
                        namePart,
                        emailPart,
                        phonePart,
                        tenantIdPart,
                        CREATOR_ID));

        assertEquals(
                org.springframework.http.HttpStatus.BAD_REQUEST,
                error.getStatus());
        verify(tenantUserRepository, never())
                .save(any(TenantUser.class));
    }

    @Test
    void bootstrapAccountsUseTheSystemCreatorMarker() {
        AdminUser admin = AdminUser.builder().build();
        TenantUser tenantAdmin = TenantUser.builder().build();
        RecruiterUser recruiter = RecruiterUser.builder().build();

        assertEquals(AdminUser.SYSTEM_CREATOR, admin.getCreatedBy());
        assertEquals(TenantUser.SYSTEM_CREATOR, tenantAdmin.getCreatedBy());
        assertEquals(RecruiterUser.SYSTEM_CREATOR, recruiter.getCreatedBy());
        assertEquals(false, admin.isEmailVerified());
        assertEquals(false, admin.isPhoneVerified());
        assertEquals(false, tenantAdmin.isEmailVerified());
        assertEquals(false, tenantAdmin.isPhoneVerified());
        assertEquals(false, recruiter.isEmailVerified());
        assertEquals(false, recruiter.isPhoneVerified());
    }

    @Test
    void newRecruiterStoresTheCreatorTenantId() {
        String tenantAdminId = "tenant-admin-id";
        String tenantId = "tenant-1";
        when(tenantUserRepository.findByIdAndTenantId(
                tenantAdminId,
                tenantId))
                .thenReturn(Mono.just(TenantUser.builder()
                        .id(tenantAdminId)
                        .tenantId(tenantId)
                        .build()));
        when(tenantSettingsRepository.findById(tenantId))
                .thenReturn(Mono.just(TenantSettings.builder()
                        .id(tenantId)
                        .subdomain("tenant")
                        .companyName("Mutex Tenant")
                        .build()));
        when(recruiterUserRepository
                .existsByCompanyEmailAndTenantIdAndActive(
                        "recruiter@example.com",
                        tenantId,
                        1))
                .thenReturn(Mono.just(false));
        when(jwtService.generateOnboardingToken(
                anyString(),
                eq("recruiter@example.com"),
                eq("tenant-1")))
                .thenReturn("recruiter-onboarding-token");
        when(recruiterUserRepository.save(
                any(RecruiterUser.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));
        when(otpService.sendRecruiterOnboardingEmail(
                eq("recruiter@example.com"),
                eq("recruiter-onboarding-token"),
                any(TenantSettings.class)))
                .thenReturn(Mono.empty());

        StepVerifier.create(tenantAdminController.createRecruiter(
                        new TenantAdminController
                                .CreateRecruiterRequest(
                                "Recruiter",
                                "recruiter@example.com"),
                        tenantAuthentication(
                                tenantAdminId,
                                tenantId)))
                .assertNext(response -> {
                    assertEquals(
                            tenantAdminId,
                            response.getData().getCreatedBy());
                    assertEquals(
                            tenantId,
                            response.getData().getTenantId());
                    assertEquals(
                            false,
                            response.getData().isEmailVerified());
                    assertEquals(
                            null,
                            response.getData().getPasswordHash());
                })
                .verifyComplete();

        verify(otpService).sendRecruiterOnboardingEmail(
                eq("recruiter@example.com"),
                eq("recruiter-onboarding-token"),
                any(TenantSettings.class));
        verify(passwordEncoder, never()).encode(anyString());
    }

    @Test
    void tenantAdminCanUpdateSharedBrandingWithoutChangingIdentity() {
        TenantUser tenant = TenantUser.builder()
                .id("tenant-admin-id")
                .tenantId("tenant-1")
                .name("Tenant Owner")
                .email("owner@example.com")
                .phone("+91 98765 43210")
                .build();
        TenantSettings settings = TenantSettings.builder()
                .id("tenant-1")
                .companyName("Original Company")
                .companyLogoKey("logos/tenant-admin-id.png")
                .themeColor(TenantSettings.DEFAULT_THEME_COLOR)
                .build();
        when(companyNamePart.value()).thenReturn("Updated Company");
        when(themeColorPart.value()).thenReturn("#2563EB");
        when(tenantUserRepository.findByIdAndTenantId(
                "tenant-admin-id",
                "tenant-1"))
                .thenReturn(Mono.just(tenant));
        when(tenantSettingsRepository.findById("tenant-1"))
                .thenReturn(Mono.just(settings));
        when(tenantSettingsRepository.save(any(TenantSettings.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));

        StepVerifier.create(tenantAdminController.updateBranding(
                        companyNamePart,
                        themeColorPart,
                        null,
                        tenantAuthentication(
                                "tenant-admin-id",
                                "tenant-1")))
                .assertNext(response -> {
                    TenantAdminResponse updated = response.getData();
                    assertEquals(
                            "Updated Company",
                            updated.companyName());
                    assertEquals("#2563EB", updated.themeColor());
                    assertEquals("Tenant Owner", updated.name());
                    assertEquals(
                            "owner@example.com",
                            updated.email());
                    assertEquals(
                            "+91 98765 43210",
                            updated.phone());
                    assertEquals(
                            "logos/tenant-admin-id.png",
                            updated.companyLogoKey());
                })
                .verifyComplete();
    }

    @Test
    void tenantAdminCanUpdateTheirOwnNameWithoutChangingTenantSettings() {
        TenantUser tenantAdmin = TenantUser.builder()
                .id("tenant-admin-id")
                .tenantId("tenant-1")
                .name("Original Owner")
                .email("owner@example.com")
                .build();
        TenantSettings settings = TenantSettings.builder()
                .id("tenant-1")
                .companyName("Shared Company")
                .companyLogoKey("logos/tenant-1.png")
                .themeColor("#2563EB")
                .build();
        when(tenantUserRepository.findByIdAndTenantId(
                "tenant-admin-id",
                "tenant-1"))
                .thenReturn(Mono.just(tenantAdmin));
        when(tenantUserRepository.save(any(TenantUser.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));
        when(tenantSettingsRepository.findById("tenant-1"))
                .thenReturn(Mono.just(settings));

        StepVerifier.create(tenantAdminController.updateProfile(
                        new TenantAdminController.UpdateProfileRequest(
                                "Updated Owner"),
                        tenantAuthentication(
                                "tenant-admin-id",
                                "tenant-1")))
                .assertNext(response -> {
                    assertEquals(
                            "Updated Owner",
                            response.getData().name());
                    assertEquals(
                            "Shared Company",
                            response.getData().companyName());
                    assertEquals(
                            "tenant-1",
                            response.getData().tenantId());
                })
                .verifyComplete();

        assertEquals("Shared Company", settings.getCompanyName());
        verify(tenantSettingsRepository, never())
                .save(any(TenantSettings.class));
    }

    @Test
    void passwordOnboardingLeavesTenantPendingUntilFirstLogin() {
        TenantUser tenantAdmin = TenantUser.builder()
                .id("tenant-admin-id")
                .tenantId("tenant-1")
                .name("Tenant Owner")
                .email("owner@example.com")
                .emailVerified(false)
                .build();
        TenantSettings settings = TenantSettings.builder()
                .id("tenant-1")
                .companyName("Shared Company")
                .numberOfAdmins(1)
                .tenantActive(false)
                .build();
        when(jwtService.isValid("tenant-onboarding-token"))
                .thenReturn(true);
        when(jwtService.getUserId("tenant-onboarding-token"))
                .thenReturn("tenant-admin-id");
        when(jwtService.getRole("tenant-onboarding-token"))
                .thenReturn("ONBOARDING");
        when(jwtService.getEmail("tenant-onboarding-token"))
                .thenReturn("owner@example.com");
        when(jwtService.getTenantId("tenant-onboarding-token"))
                .thenReturn("tenant-1");
        when(tenantRequestResolver.resolveRequired(any()))
                .thenReturn(Mono.just(settings));
        when(tenantUserRepository.findByIdAndTenantId(
                "tenant-admin-id",
                "tenant-1"))
                .thenReturn(Mono.just(tenantAdmin));
        when(recruiterUserRepository.findByIdAndTenantId(
                "tenant-admin-id",
                "tenant-1"))
                .thenReturn(Mono.empty());
        when(passwordEncoder.encode("chosen-password"))
                .thenReturn("encoded-password");
        when(tenantUserRepository.save(any(TenantUser.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));
        when(tenantUserRepository.countByTenantIdAndActive(
                "tenant-1",
                1))
                .thenReturn(Mono.just(1L));
        when(tenantSettingsRepository.findById("tenant-1"))
                .thenReturn(Mono.just(settings));
        when(tenantSettingsRepository.save(any(TenantSettings.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));

        StepVerifier.create(tenantAdminController.onboard(
                        new TenantAdminController.OnboardRequest(
                                "tenant-onboarding-token",
                                "chosen-password"),
                        MockServerWebExchange.from(
                                MockServerHttpRequest.get(
                                        "https://tenant.localhost"))))
                .assertNext(response -> assertEquals(
                        "ok",
                        response.getData()))
                .verifyComplete();

        assertEquals(true, tenantAdmin.isEmailVerified());
        assertEquals(false, tenantAdmin.isPhoneVerified());
        assertEquals("encoded-password", tenantAdmin.getPasswordHash());
        assertEquals(false, settings.isTenantActive());
        assertEquals(null, settings.getActivatedAt());
        assertEquals(1, settings.getNumberOfAdmins());
    }

    @Test
    void removingTheOnlyTenantAdminDeactivatesTheTenant() {
        TenantUser tenantAdmin = TenantUser.builder()
                .id("tenant-admin-id")
                .tenantId("tenant-1")
                .email("owner@example.com")
                .build();
        TenantSettings settings = TenantSettings.builder()
                .id("tenant-1")
                .numberOfAdmins(1)
                .tenantActive(true)
                .build();
        when(tenantUserRepository.findById("tenant-admin-id"))
                .thenReturn(Mono.just(tenantAdmin));
        when(tenantSettingsRepository.findById("tenant-1"))
                .thenReturn(Mono.just(settings));
        when(tenantUserRepository.save(any(TenantUser.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));
        when(tenantUserRepository.countByTenantIdAndActive(
                "tenant-1",
                1))
                .thenReturn(Mono.just(0L));
        when(tenantSettingsRepository.save(any(TenantSettings.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));

        StepVerifier.create(adminController.deactivateTenantAdmin(
                        "tenant-admin-id"))
                .assertNext(response -> {
                    assertEquals(
                            0,
                            response.getData().numberOfAdmins());
                    assertEquals(
                            false,
                            response.getData().tenantActive());
                })
                .verifyComplete();

        assertEquals(0, tenantAdmin.getActive());
        assertEquals(false, settings.isTenantActive());
    }

    @Test
    void removingOneOfMultipleTenantAdminsKeepsTheTenantActive() {
        TenantUser tenantAdmin = TenantUser.builder()
                .id("tenant-admin-2")
                .tenantId("tenant-1")
                .email("second@example.com")
                .build();
        TenantSettings settings = TenantSettings.builder()
                .id("tenant-1")
                .numberOfAdmins(2)
                .tenantActive(true)
                .build();
        when(tenantUserRepository.findById("tenant-admin-2"))
                .thenReturn(Mono.just(tenantAdmin));
        when(tenantSettingsRepository.findById("tenant-1"))
                .thenReturn(Mono.just(settings));
        when(tenantUserRepository.save(any(TenantUser.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));
        when(tenantUserRepository.countByTenantIdAndActive(
                "tenant-1",
                1))
                .thenReturn(Mono.just(1L));
        when(tenantSettingsRepository.save(any(TenantSettings.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));

        StepVerifier.create(adminController.deactivateTenantAdmin(
                        "tenant-admin-2"))
                .assertNext(response -> {
                    assertEquals(
                            1,
                            response.getData().numberOfAdmins());
                    assertEquals(
                            true,
                            response.getData().tenantActive());
                })
                .verifyComplete();

        assertEquals(true, settings.isTenantActive());
    }

    @Test
    void platformAdminCanDeactivateAnEntireTenant() {
        TenantSettings settings = TenantSettings.builder()
                .id("tenant-1")
                .numberOfAdmins(2)
                .tenantActive(true)
                .build();
        when(tenantSettingsRepository.findById("tenant-1"))
                .thenReturn(Mono.just(settings));
        when(tenantUserRepository.countByTenantIdAndActive(
                "tenant-1",
                1))
                .thenReturn(Mono.just(2L));
        when(tenantSettingsRepository.save(any(TenantSettings.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));

        StepVerifier.create(adminController.updateTenantStatus(
                        "tenant-1",
                        new AdminController.UpdateTenantStatusRequest(
                                false)))
                .assertNext(response -> {
                    assertEquals(
                            2,
                            response.getData().numberOfAdmins());
                    assertEquals(
                            false,
                            response.getData().tenantActive());
                })
                .verifyComplete();

        assertEquals(false, settings.isTenantActive());
        assertEquals(true, settings.getActivatedAt() != null);
    }

    @Test
    void recruiterOnboardingTokenSetsTheirChosenPassword() {
        RecruiterUser recruiter = RecruiterUser.builder()
                .id("recruiter-id")
                .tenantId("tenant-1")
                .name("Recruiter")
                .companyEmail("recruiter@example.com")
                .emailVerified(false)
                .build();
        when(jwtService.isValid("recruiter-onboarding-token"))
                .thenReturn(true);
        when(jwtService.getUserId("recruiter-onboarding-token"))
                .thenReturn("recruiter-id");
        when(jwtService.getRole("recruiter-onboarding-token"))
                .thenReturn("ONBOARDING");
        when(jwtService.getEmail("recruiter-onboarding-token"))
                .thenReturn("recruiter@example.com");
        when(jwtService.getTenantId("recruiter-onboarding-token"))
                .thenReturn("tenant-1");
        TenantSettings settings = TenantSettings.builder()
                .id("tenant-1")
                .build();
        when(tenantRequestResolver.resolveRequired(any()))
                .thenReturn(Mono.just(settings));
        when(tenantUserRepository.findByIdAndTenantId(
                "recruiter-id",
                "tenant-1"))
                .thenReturn(Mono.empty());
        when(recruiterUserRepository.findByIdAndTenantId(
                "recruiter-id",
                "tenant-1"))
                .thenReturn(Mono.just(recruiter));
        when(passwordEncoder.encode("chosen-password"))
                .thenReturn("encoded-password");
        when(recruiterUserRepository.save(any(RecruiterUser.class)))
                .thenAnswer(invocation -> Mono.just(
                        invocation.getArgument(0)));

        StepVerifier.create(tenantAdminController.onboard(
                        new TenantAdminController.OnboardRequest(
                                "recruiter-onboarding-token",
                                "chosen-password"),
                        MockServerWebExchange.from(
                                MockServerHttpRequest.get(
                                        "https://tenant.localhost"))))
                .assertNext(response -> assertEquals(
                        "ok",
                        response.getData()))
                .verifyComplete();

        assertEquals(true, recruiter.isEmailVerified());
        assertEquals(false, recruiter.isPhoneVerified());
        assertEquals(
                "encoded-password",
                recruiter.getPasswordHash());
    }

    @Test
    void tenantAdminCannotDeleteAnotherTenantsRecruiter() {
        when(tenantUserRepository.findByIdAndTenantId(
                "tenant-admin-1",
                "tenant-1"))
                .thenReturn(Mono.just(TenantUser.builder()
                        .id("tenant-admin-1")
                        .tenantId("tenant-1")
                        .build()));
        RecruiterUser recruiter = RecruiterUser.builder()
                .id("recruiter-2")
                .tenantId("tenant-2")
                .build();
        when(recruiterUserRepository.findByIdAndTenantId(
                "recruiter-2",
                "tenant-1"))
                .thenReturn(Mono.empty());

        StepVerifier.create(tenantAdminController.deleteRecruiter(
                        "recruiter-2",
                        tenantAuthentication(
                                "tenant-admin-1",
                                "tenant-1")))
                .expectErrorSatisfies(error -> assertEquals(
                        org.springframework.http.HttpStatus.NOT_FOUND,
                        ((ApiException) error).getStatus()))
                .verify();

        verify(recruiterUserRepository, never())
                .save(any(RecruiterUser.class));
    }

    private static UsernamePasswordAuthenticationToken tenantAuthentication(
            String userId,
            String tenantId) {
        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(userId, null);
        authentication.setDetails(new TenantRequestScope(tenantId));
        return authentication;
    }
}
