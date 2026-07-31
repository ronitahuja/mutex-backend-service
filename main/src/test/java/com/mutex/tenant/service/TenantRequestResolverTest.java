package com.mutex.tenant.service;

import com.mutex.common.exception.ApiException;
import com.mutex.tenant.model.TenantSettings;
import com.mutex.tenant.repository.TenantSettingsRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TenantRequestResolverTest {
    @Mock
    private TenantSettingsRepository tenantSettingsRepository;

    private TenantRequestResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new TenantRequestResolver(
                tenantSettingsRepository,
                "mutex.com,localhost");
    }

    @Test
    void resolvesTenantFromBrowserOriginBeforeApiHost() {
        TenantSettings settings = TenantSettings.builder()
                .id("tenant-a-id")
                .subdomain("a")
                .build();
        when(tenantSettingsRepository.findBySubdomain("a"))
                .thenReturn(Mono.just(settings));
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("https://api.mutex.com/api/auth")
                        .header(HttpHeaders.ORIGIN, "https://a.mutex.com"));

        StepVerifier.create(resolver.resolveRequired(exchange))
                .assertNext(resolved -> assertEquals(
                        "tenant-a-id",
                        resolved.getId()))
                .verifyComplete();
    }

    @Test
    void supportsTenantDotLocalhostForLocalDevelopment() {
        TenantSettings settings = TenantSettings.builder()
                .id("tenant-local-id")
                .subdomain("acme")
                .build();
        when(tenantSettingsRepository.findBySubdomain("acme"))
                .thenReturn(Mono.just(settings));
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get(
                        "http://acme.localhost:8080/api/public/tenant-context"));

        StepVerifier.create(resolver.resolveRequired(exchange))
                .assertNext(resolved -> assertEquals(
                        "tenant-local-id",
                        resolved.getId()))
                .verifyComplete();
    }

    @Test
    void apexAndReservedApiHostsCannotSelectATenant() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get(
                        "https://api.mutex.com/api/public/tenant-context"));

        StepVerifier.create(resolver.resolveRequired(exchange))
                .expectErrorMatches(error -> error instanceof ApiException
                        && error.getMessage().contains(
                                "organization's Mutex subdomain"))
                .verify();

        verify(tenantSettingsRepository, never())
                .findBySubdomain(org.mockito.ArgumentMatchers.anyString());
    }
}
