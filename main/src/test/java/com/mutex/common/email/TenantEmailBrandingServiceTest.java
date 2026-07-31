package com.mutex.common.email;

import com.mutex.storage.R2StorageService;
import com.mutex.tenant.model.TenantSettings;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.io.ByteArrayInputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TenantEmailBrandingServiceTest {
    @Mock
    private R2StorageService r2StorageService;

    private TenantEmailBrandingService service;

    @BeforeEach
    void setUp() {
        service = new TenantEmailBrandingService(
                r2StorageService,
                "https://api.mutex.com");
    }

    @Test
    void loadsSafeRasterLogoForInlineDelivery() {
        byte[] logo = new byte[] {1, 2, 3, 4};
        when(r2StorageService.openObject(
                "logos/tenant-1.png",
                null))
                .thenReturn(Mono.just(new R2StorageService.StoredObject(
                        new ByteArrayInputStream(logo),
                        logo.length,
                        "image/png",
                        null,
                        "etag")));

        StepVerifier.create(service.resolve(settings(
                        "logos/tenant-1.png")))
                .assertNext(branding -> {
                    assertEquals("Acme", branding.companyName());
                    assertEquals("#4F46E5", branding.themeColor());
                    assertEquals(
                            "image/png",
                            branding.logo().contentType());
                    assertArrayEquals(
                            logo,
                            branding.logo().content());
                })
                .verifyComplete();
    }

    @Test
    void usesPublicAssetFallbackForSvgLogo() {
        StepVerifier.create(service.resolve(settings(
                        "logos/tenant-1.svg")))
                .assertNext(branding -> {
                    assertEquals("Acme", branding.companyName());
                    assertEquals("#4F46E5", branding.themeColor());
                    assertEquals(
                            "https://api.mutex.com/api/public/logos/"
                                    + "tenant-1.svg",
                            branding.logo().externalUrl());
                })
                .verifyComplete();

        verify(r2StorageService, never()).openObject(
                "logos/tenant-1.svg",
                null);
    }

    private static TenantSettings settings(String logoKey) {
        return TenantSettings.builder()
                .id("tenant-1")
                .companyName("Acme")
                .themeColor("#4F46E5")
                .companyLogoKey(logoKey)
                .build();
    }
}
