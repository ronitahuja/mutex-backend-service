package com.mutex.tenant.service;

import com.mutex.common.exception.ApiException;
import com.mutex.tenant.model.TenantSettings;
import com.mutex.tenant.repository.TenantSettingsRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Resolves browser tenant context from infrastructure-controlled request
 * metadata. Tenant IDs supplied in query parameters, request bodies, or custom
 * client headers are deliberately ignored.
 */
@Service
public class TenantRequestResolver {
    public static final String TENANT_ATTRIBUTE =
            TenantRequestResolver.class.getName() + ".tenant";
    public static final String REQUIRED_MESSAGE =
            "Open this page using your organization's Mutex subdomain.";

    private static final Set<String> RESERVED_HOST_LABELS = Set.of(
            "admin", "api", "app", "mail", "status", "support", "www");

    private final TenantSettingsRepository tenantSettingsRepository;
    private final List<String> rootDomains;

    public TenantRequestResolver(
            TenantSettingsRepository tenantSettingsRepository,
            @Value("${app.tenancy.root-domains}") String configuredRootDomains) {
        this.tenantSettingsRepository = tenantSettingsRepository;
        this.rootDomains = parseRootDomains(configuredRootDomains);
    }

    public Mono<TenantSettings> resolveRequired(ServerWebExchange exchange) {
        Object cached = exchange.getAttribute(TENANT_ATTRIBUTE);
        if (cached instanceof TenantSettings settings) {
            return Mono.just(settings);
        }
        return resolveSubdomain(exchange.getRequest())
                .flatMap(tenantSettingsRepository::findBySubdomain)
                .switchIfEmpty(Mono.error(ApiException.forbidden(
                        REQUIRED_MESSAGE)))
                .doOnNext(settings -> exchange.getAttributes().put(
                        TENANT_ATTRIBUTE,
                        settings));
    }

    public Mono<String> resolveSubdomain(ServerHttpRequest request) {
        String originHost = originHost(
                request.getHeaders().getFirst(HttpHeaders.ORIGIN));
        String subdomain = subdomainFor(originHost);
        if (subdomain == null) {
            subdomain = subdomainFor(request.getURI().getHost());
        }
        return subdomain == null ? Mono.empty() : Mono.just(subdomain);
    }

    public Mono<TenantSettings> resolveRequired(
            String origin,
            String requestHost) {
        String subdomain = subdomainFor(originHost(origin));
        if (subdomain == null) {
            subdomain = subdomainFor(hostnameFromHostHeader(requestHost));
        }
        if (subdomain == null) {
            return Mono.error(ApiException.forbidden(REQUIRED_MESSAGE));
        }
        return tenantSettingsRepository.findBySubdomain(subdomain)
                .switchIfEmpty(Mono.error(ApiException.forbidden(
                        REQUIRED_MESSAGE)));
    }

    static List<String> parseRootDomains(String configuredRootDomains) {
        List<String> parsed = Arrays.stream(
                        configuredRootDomains == null
                                ? new String[0]
                                : configuredRootDomains.split(","))
                .map(String::trim)
                .map(value -> value.toLowerCase(Locale.ROOT))
                .map(value -> value.startsWith(".")
                        ? value.substring(1)
                        : value)
                .filter(value -> !value.isBlank())
                .distinct()
                .toList();
        if (parsed.isEmpty()) {
            throw new IllegalStateException(
                    "At least one tenant root domain must be configured");
        }
        return parsed;
    }

    private String subdomainFor(String hostname) {
        if (hostname == null || hostname.isBlank()) {
            return null;
        }
        String normalized = hostname.toLowerCase(Locale.ROOT);
        for (String rootDomain : rootDomains) {
            String suffix = "." + rootDomain;
            if (!normalized.endsWith(suffix)) {
                continue;
            }
            String label = normalized.substring(
                    0,
                    normalized.length() - suffix.length());
            if (!label.contains(".")
                    && !label.isBlank()
                    && !RESERVED_HOST_LABELS.contains(label)) {
                return label;
            }
        }
        return null;
    }

    private static String originHost(String origin) {
        if (origin == null || origin.isBlank() || "null".equals(origin)) {
            return null;
        }
        try {
            return URI.create(origin).getHost();
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static String hostnameFromHostHeader(String host) {
        if (host == null || host.isBlank()) {
            return null;
        }
        try {
            return URI.create("http://" + host).getHost();
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
