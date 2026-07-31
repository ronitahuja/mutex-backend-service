package com.mutex.tenant.controller;

import com.mutex.common.dto.ApiResponse;
import com.mutex.tenant.dto.PublicTenantContextResponse;
import com.mutex.tenant.service.TenantRequestResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/public/tenant-context")
@RequiredArgsConstructor
public class PublicTenantController {
    private final TenantRequestResolver tenantRequestResolver;

    @GetMapping
    public Mono<ApiResponse<PublicTenantContextResponse>> getTenantContext(
            ServerWebExchange exchange) {
        return tenantRequestResolver.resolveRequired(exchange)
                .map(PublicTenantContextResponse::from)
                .map(ApiResponse::success);
    }
}
