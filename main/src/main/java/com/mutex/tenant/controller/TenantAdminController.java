package com.mutex.tenant.controller;

import com.mutex.auth.model.RecruiterUser;
import com.mutex.auth.model.TenantUser;
import com.mutex.auth.model.UserRole;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.repository.TenantUserRepository;
import com.mutex.auth.service.JwtService;
import com.mutex.auth.service.OtpService;
import com.mutex.common.dto.ApiResponse;
import com.mutex.common.exception.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.UUID;

@RestController
@RequestMapping("/api/tenant-admin")
@RequiredArgsConstructor
@Slf4j
public class TenantAdminController {

    private final TenantUserRepository tenantUserRepository;
    private final RecruiterUserRepository recruiterUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final OtpService otpService;

    @GetMapping("/me")
    public Mono<ApiResponse<TenantUser>> getProfile(Authentication auth) {
        return tenantUserRepository.findById(auth.getName())
                .switchIfEmpty(Mono.error(ApiException.notFound("Tenant Admin not found")))
                .map(user -> {
                    user.setPasswordHash(null);
                    return ApiResponse.success("ok", user);
                });
    }

    @PutMapping("/me")
    public Mono<ApiResponse<TenantUser>> updateProfile(
            @Valid @RequestBody UpdateProfileRequest req,
            Authentication auth) {
        return tenantUserRepository.findById(auth.getName())
                .switchIfEmpty(Mono.error(ApiException.notFound("Tenant Admin not found")))
                .flatMap(user -> {
                    user.setName(req.name());
                    user.setUpdatedAt(LocalDateTime.now());
                    return tenantUserRepository.save(user);
                })
                .map(saved -> {
                    saved.setPasswordHash(null);
                    return ApiResponse.success("Profile updated", saved);
                });
    }

    @GetMapping("/recruiters")
    public Flux<RecruiterUser> listRecruiters(Authentication auth) {
        return recruiterUserRepository.findByTenantId(auth.getName())
                .map(r -> {
                    r.setPasswordHash(null);
                    return r;
                });
    }

    @PostMapping("/recruiters")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<ApiResponse<RecruiterUser>> createRecruiter(
            @RequestBody CreateRecruiterRequest req,
            Authentication auth) {
        return tenantUserRepository.findById(auth.getName())
                .switchIfEmpty(Mono.error(ApiException.unauthorized("Not a tenant admin")))
                .flatMap(tenant -> 
                        recruiterUserRepository.existsByCompanyEmail(req.companyEmail())
                                .flatMap(exists -> {
                                    if (exists) return Mono.error(ApiException.conflict("Email already registered"));
                                    RecruiterUser r = RecruiterUser.builder()
                                            .id(UUID.randomUUID().toString())
                                            .name(req.name())
                                            .companyEmail(req.companyEmail())
                                            .passwordHash(passwordEncoder.encode(req.password()))
                                            .companyName(tenant.getCompanyName())
                                            .tenantId(tenant.getId())
                                            .role(UserRole.RECRUITER)
                                            .emailVerified(true) // For now, assuming tenant verified them
                                            .createdAt(LocalDateTime.now())
                                            .updatedAt(LocalDateTime.now())
                                            .build();
                                    return recruiterUserRepository.save(r);
                                })
                )
                .map(saved -> {
                    saved.setPasswordHash(null);
                    return ApiResponse.success("Recruiter created", saved);
                });
    }

    @DeleteMapping("/recruiters/{id}")
    public Mono<ApiResponse<Void>> deleteRecruiter(@PathVariable String id, Authentication auth) {
        return recruiterUserRepository.findById(id)
                .flatMap(r -> {
                    if (!auth.getName().equals(r.getTenantId())) {
                        return Mono.error(ApiException.forbidden("Not your recruiter"));
                    }
                    r.setActive(0);
                    r.setCompanyEmail(r.getCompanyEmail() + "_deleted_" + System.currentTimeMillis());
                    return recruiterUserRepository.save(r);
                })
                .thenReturn(ApiResponse.success("Recruiter removed", null));
    }

    // Onboarding endpoints
    @PostMapping("/public/onboard")
    public Mono<ApiResponse<String>> onboard(@RequestBody OnboardRequest req) {
        if (!jwtService.isValid(req.token())) {
            return Mono.error(ApiException.badRequest("Invalid or expired token"));
        }
        
        String userId = jwtService.getUserId(req.token());
        String role = jwtService.getRole(req.token());
        
        if (!"ONBOARDING".equals(role)) {
            return Mono.error(ApiException.badRequest("Invalid token purpose"));
        }

        return tenantUserRepository.findById(userId)
                .switchIfEmpty(Mono.error(ApiException.badRequest("User not found")))
                .flatMap(user -> {
                    user.setPasswordHash(passwordEncoder.encode(req.password()));
                    user.setEmailVerified(true);
                    return tenantUserRepository.save(user);
                })
                .map(saved -> ApiResponse.success("Password set successfully. You can now login.", "ok"));
    }

    public record CreateRecruiterRequest(String name, String companyEmail, String password) {}
    public record OnboardRequest(String token, String password) {}
    public record UpdateProfileRequest(
            @NotBlank(message = "Name is required")
            @Size(min = 2, max = 120, message = "Name must be between 2 and 120 characters")
            String name) {
        public UpdateProfileRequest {
            if (name != null) name = name.trim();
        }
    }
}
