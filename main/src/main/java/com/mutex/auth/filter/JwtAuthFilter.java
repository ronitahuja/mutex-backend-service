package com.mutex.auth.filter;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mutex.admin.AdminUserRepository;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.repository.TenantUserRepository;
import com.mutex.auth.security.CandidateRequestScope;
import com.mutex.auth.security.TenantRequestScope;
import com.mutex.auth.service.JwtService;
import com.mutex.common.dto.ApiResponse;
import com.mutex.recruiter.repository.ProjectAccessRepository;
import com.mutex.tenant.service.TenantAccessService;
import com.mutex.tenant.service.TenantRequestResolver;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
@Slf4j
public class JwtAuthFilter implements WebFilter {
    private final JwtService jwtService;
    private final AdminUserRepository adminUserRepository;
    private final TenantUserRepository tenantUserRepository;
    private final RecruiterUserRepository recruiterUserRepository;
    private final ProjectAccessRepository projectAccessRepository;
    private final TenantAccessService tenantAccessService;
    private final TenantRequestResolver tenantRequestResolver;
    private final ObjectMapper objectMapper;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String authHeader = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return chain.filter(exchange);
        }
        String token = authHeader.substring(7);
        Claims claims;
        try {
            claims = jwtService.parseToken(token);
        } catch (Exception e) {
            log.warn("Invalid JWT token received");
            return reject(exchange, HttpStatus.UNAUTHORIZED);
        }

        String subject = claims.getSubject();
        String role = claims.get("role", String.class);
        return resolveRequestTenant(exchange, role)
                .flatMap(requestTenant -> validateIdentity(
                        subject,
                        role,
                        claims,
                        requestTenant.orElse(null))
                        .map(decision -> new ScopedIdentityDecision(
                                decision,
                                requestTenant.orElse(null))))
                .onErrorResume(error -> {
                    if (error instanceof com.mutex.common.exception.ApiException) {
                        log.debug("Rejected request without a valid tenant host");
                        return reject(exchange, HttpStatus.FORBIDDEN)
                                .then(Mono.empty());
                    }
                    log.error(
                            "Could not validate the authenticated account: {}",
                            error.getClass().getSimpleName());
                    return reject(
                            exchange,
                            HttpStatus.SERVICE_UNAVAILABLE)
                            .then(Mono.empty());
                })
                .flatMap(scopedDecision -> {
                    IdentityDecision decision = scopedDecision.decision();
                    if (decision == IdentityDecision.TENANT_INACTIVE) {
                        log.debug(
                                "Rejected token because its tenant is inactive");
                        return rejectTenantInactive(exchange);
                    }
                    if (decision != IdentityDecision.ACTIVE) {
                        log.warn("Rejected token for an inactive or unsupported account role");
                        return reject(exchange, HttpStatus.UNAUTHORIZED);
                    }
                    UsernamePasswordAuthenticationToken auth =
                            new UsernamePasswordAuthenticationToken(
                                    subject,
                                    null,
                                    List.of(new SimpleGrantedAuthority(
                                            "ROLE_" + role)));
                    if ("CANDIDATE".equals(role)) {
                        auth.setDetails(new CandidateRequestScope(
                                claims.get("email", String.class),
                                claims.get("tenantId", String.class),
                                claims.get("projectId", String.class),
                                claims.get(
                                        "projectAccessId",
                                        String.class)));
                    } else if ("TENANT_ADMIN".equals(role)
                            || "RECRUITER".equals(role)) {
                        if (scopedDecision.tenantId() == null) {
                            return reject(
                                    exchange,
                                    HttpStatus.FORBIDDEN);
                        }
                        auth.setDetails(new TenantRequestScope(
                                scopedDecision.tenantId()));
                    }
                    return chain.filter(exchange)
                            .contextWrite(ReactiveSecurityContextHolder
                                    .withAuthentication(auth));
                });
    }

    private Mono<IdentityDecision> validateIdentity(
            String subject,
            String role,
            Claims claims,
            String requestTenantId) {
        if (subject == null || subject.isBlank()
                || role == null || role.isBlank()) {
            return Mono.just(IdentityDecision.INVALID);
        }
        return switch (role) {
            case "ADMIN" -> adminUserRepository.findById(subject)
                    .filter(admin -> admin.getActive() == 1)
                    .map(ignored -> IdentityDecision.ACTIVE)
                    .defaultIfEmpty(IdentityDecision.INVALID);
            case "TENANT_ADMIN" ->
                    tenantUserRepository.findByIdAndTenantId(
                                    subject,
                                    requestTenantId)
                            .filter(user -> user.getActive() == 1
                                    && user.isEmailVerified()
                                    && user.getRole() != null
                                    && "TENANT_ADMIN".equals(
                                            user.getRole().name()))
                            .flatMap(user -> tenantIdentityDecision(
                                    user.getTenantId(),
                                    claims.get("tenantId", String.class),
                                    requestTenantId))
                            .defaultIfEmpty(IdentityDecision.INVALID);
            case "RECRUITER" ->
                    recruiterUserRepository.findByIdAndTenantId(
                                    subject,
                                    requestTenantId)
                            .filter(user -> user.getActive() == 1
                                    && user.isEmailVerified()
                                    && user.getRole() != null
                                    && "RECRUITER".equals(
                                            user.getRole().name()))
                            .flatMap(user -> tenantIdentityDecision(
                                    user.getTenantId(),
                                    claims.get("tenantId", String.class),
                                    requestTenantId))
                            .defaultIfEmpty(IdentityDecision.INVALID);
            case "CANDIDATE" -> {
                String tenantId = claims.get("tenantId", String.class);
                String projectId = claims.get("projectId", String.class);
                String email = claims.get("email", String.class);
                String projectAccessId = claims.get(
                        "projectAccessId",
                        String.class);
                if (tenantId == null || tenantId.isBlank()
                        || !tenantId.equals(requestTenantId)
                        || projectId == null || projectId.isBlank()
                        || email == null || email.isBlank()
                        || !subject.equalsIgnoreCase(email)
                        || projectAccessId == null
                        || projectAccessId.isBlank()) {
                    yield Mono.just(IdentityDecision.INVALID);
                }
                yield projectAccessRepository.findByIdAndTenantId(
                                projectAccessId,
                                requestTenantId)
                        .filter(access -> access.getActive() == 1
                                && access.isOtpVerified()
                                && access.getStartedAt() != null
                                && projectId.equals(access.getProjectId())
                                && subject.equalsIgnoreCase(
                                        access.getCandidateEmail()))
                        .flatMap(ignored -> tenantDecision(tenantId))
                        .defaultIfEmpty(IdentityDecision.INVALID);
            }
            default -> Mono.just(IdentityDecision.INVALID);
        };
    }

    private Mono<Optional<String>> resolveRequestTenant(
            ServerWebExchange exchange,
            String role) {
        if ("ADMIN".equals(role)) {
            return Mono.just(Optional.empty());
        }
        if (!"TENANT_ADMIN".equals(role)
                && !"RECRUITER".equals(role)
                && !"CANDIDATE".equals(role)) {
            return Mono.just(Optional.empty());
        }
        return tenantRequestResolver.resolveRequired(exchange)
                .map(settings -> Optional.of(settings.getId()));
    }

    private Mono<IdentityDecision> tenantIdentityDecision(
            String databaseTenantId,
            String tokenTenantId,
            String requestTenantId) {
        if (databaseTenantId == null
                || !databaseTenantId.equals(tokenTenantId)
                || !databaseTenantId.equals(requestTenantId)) {
            return Mono.just(IdentityDecision.INVALID);
        }
        return tenantDecision(databaseTenantId);
    }

    private Mono<IdentityDecision> tenantDecision(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return Mono.just(IdentityDecision.INVALID);
        }
        return tenantAccessService.isTenantActive(tenantId)
                .map(active -> active
                        ? IdentityDecision.ACTIVE
                        : IdentityDecision.TENANT_INACTIVE);
    }

    private Mono<Void> rejectTenantInactive(ServerWebExchange exchange) {
        exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
        exchange.getResponse().getHeaders().setContentType(
                MediaType.APPLICATION_JSON);
        try {
            byte[] body = objectMapper.writeValueAsBytes(
                    ApiResponse.error(
                            TenantAccessService.INACTIVE_MESSAGE,
                            TenantAccessService.INACTIVE_CODE));
            return exchange.getResponse().writeWith(Mono.just(
                    exchange.getResponse()
                            .bufferFactory()
                            .wrap(body)));
        } catch (JsonProcessingException error) {
            byte[] fallback = TenantAccessService.INACTIVE_MESSAGE
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponse().getHeaders().setContentType(
                    MediaType.TEXT_PLAIN);
            return exchange.getResponse().writeWith(Mono.just(
                    exchange.getResponse()
                            .bufferFactory()
                            .wrap(fallback)));
        }
    }

    private Mono<Void> reject(
            ServerWebExchange exchange,
            HttpStatus status) {
        exchange.getResponse().setStatusCode(status);
        return exchange.getResponse().setComplete();
    }

    private enum IdentityDecision {
        ACTIVE,
        INVALID,
        TENANT_INACTIVE
    }

    private record ScopedIdentityDecision(
            IdentityDecision decision,
            String tenantId) {
    }
}
