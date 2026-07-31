package com.mutex.auth.controller;

import com.mutex.auth.dto.*;
import com.mutex.auth.security.CandidateRequestScope;
import com.mutex.auth.security.TenantRequestScope;
import com.mutex.auth.service.AuthService;
import com.mutex.auth.service.PublicAuthRateLimitService;
import com.mutex.common.dto.ApiResponse;
import com.mutex.common.exception.ApiException;
import com.mutex.tenant.service.TenantRequestResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Authentication", description = "User authentication and registration")
public class AuthController {
    private final AuthService authService;
    private final TenantRequestResolver tenantRequestResolver;
    private final PublicAuthRateLimitService publicAuthRateLimitService;

    @PostMapping("/login/tenant-admin")
    @Operation(summary = "Login as tenant admin")
    public Mono<ApiResponse<LoginResponse>> loginTenantAdmin(
            @Valid @RequestBody LoginRequest request,
            ServerWebExchange exchange) {
        return tenantRequestResolver.resolveRequired(exchange)
                .flatMap(tenant -> publicAuthRateLimitService
                        .checkAccountLogin(
                                tenant.getId(),
                                request.email(),
                                "tenant-admin")
                        .then(authService.loginTenantAdmin(
                                request,
                                tenant.getId())))
                .map(resp -> ApiResponse.success("Login successful", resp));
    }

    @PostMapping("/login/recruiter")
    @Operation(summary = "Login as recruiter user")
    public Mono<ApiResponse<LoginResponse>> loginRecruiter(
            @Valid @RequestBody LoginRequest request,
            ServerWebExchange exchange) {
        return tenantRequestResolver.resolveRequired(exchange)
                .flatMap(tenant -> publicAuthRateLimitService
                        .checkAccountLogin(
                                tenant.getId(),
                                request.email(),
                                "recruiter")
                        .then(authService.loginRecruiter(
                                request,
                                tenant.getId())))
                .map(resp -> ApiResponse.success("Login successful", resp));
    }

    @GetMapping("/candidate-invitations/{invitationToken}")
    @Operation(summary = "Check whether a candidate invitation can be started")
    public Mono<ApiResponse<CandidateInvitationAvailability>> checkCandidateInvitation(
            @PathVariable String invitationToken,
            ServerWebExchange exchange) {
        return tenantRequestResolver.resolveRequired(exchange)
                .flatMap(tenant -> authService.checkCandidateInvitation(
                        invitationToken,
                        tenant.getId()))
                .map(resp -> ApiResponse.success(resp.message(), resp));
    }

    @PostMapping("/candidate-invitations/{invitationToken}/otp")
    @Operation(summary = "Send OTP for a candidate invitation link")
    public Mono<ApiResponse<AuthResponse>> sendCandidateOtp(
            @PathVariable String invitationToken,
            ServerWebExchange exchange) {
        return tenantRequestResolver.resolveRequired(exchange)
                .flatMap(tenant -> publicAuthRateLimitService
                        .checkCandidateOtpSend(
                                tenant.getId(),
                                invitationToken)
                        .then(authService.sendCandidateOtp(
                                invitationToken,
                                tenant.getId())))
                .map(resp -> ApiResponse.success("OTP sent", resp));
    }

    @PostMapping("/candidate-invitations/{invitationToken}/verify")
    @Operation(summary = "Verify OTP and login for a candidate invitation link")
    public Mono<ApiResponse<CandidateLoginResponse>> loginCandidate(
            @PathVariable String invitationToken,
            @RequestParam String otp,
            ServerWebExchange exchange) {
        if (otp == null || !otp.matches("\\d{4,10}")) {
            return Mono.error(ApiException.badRequest(
                    "Enter a valid verification code"));
        }
        return tenantRequestResolver.resolveRequired(exchange)
                .flatMap(tenant -> publicAuthRateLimitService
                        .checkCandidateOtpVerify(
                                tenant.getId(),
                                invitationToken)
                        .then(authService.loginCandidate(
                                invitationToken,
                                otp,
                                tenant.getId())))
                .map(resp -> ApiResponse.success("Login successful. Interview session started.", resp));
    }

    @GetMapping("/me")
    @PreAuthorize("hasAnyRole('RECRUITER', 'CANDIDATE')")
    @Operation(summary = "Get current user info", security = @SecurityRequirement(name = "Bearer Authentication"))
    public Mono<ApiResponse<Object>> getCurrentUser(Authentication authentication) {
        String userId = authentication.getName();
        String role = authentication.getAuthorities().stream()
                .findFirst()
                .map(a -> a.getAuthority().replace("ROLE_", ""))
                .orElse("");
        if ("CANDIDATE".equals(role)) {
            CandidateRequestScope scope =
                    CandidateRequestScope.require(authentication);
            return authService.getCurrentCandidate(scope)
                    .map(user -> ApiResponse.success((Object) user));
        }
        return authService.getCurrentUser(
                        userId,
                        role,
                        TenantRequestScope.requireTenantId(authentication))
                .map(user -> ApiResponse.success((Object) user));
    }

    @GetMapping("/session")
    @PreAuthorize("hasAnyRole('ADMIN', 'TENANT_ADMIN', 'RECRUITER', 'CANDIDATE')")
    @Operation(
            summary = "Validate the current authenticated session",
            security = @SecurityRequirement(name = "Bearer Authentication"))
    public Mono<ApiResponse<Void>> validateSession() {
        return Mono.just(ApiResponse.successMessage("Session is active"));
    }

    @PutMapping("/me")
    @PreAuthorize("hasRole('RECRUITER')")
    @Operation(summary = "Update current user profile", security = @SecurityRequirement(name = "Bearer Authentication"))
    public Mono<ApiResponse<UserProfile>> updateCurrentUser(
            Authentication authentication,
            @Valid @RequestBody UpdateProfileRequest request) {
        String userId = authentication.getName();
        String role = authentication.getAuthorities().stream()
                .findFirst()
                .map(a -> a.getAuthority().replace("ROLE_", ""))
                .orElse("");
        return authService.updateCurrentUser(
                        userId,
                        role,
                        request.name(),
                        TenantRequestScope.requireTenantId(authentication))
                .map(user -> ApiResponse.success("Profile updated", user));
    }
}
