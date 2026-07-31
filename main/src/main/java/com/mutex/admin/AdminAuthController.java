package com.mutex.admin;

import com.mutex.auth.service.JwtService;
import com.mutex.auth.service.PublicAuthRateLimitService;
import com.mutex.common.dto.ApiResponse;
import com.mutex.common.dto.PageResponse;
import com.mutex.common.exception.ApiException;
import com.mutex.common.pagination.PageSpec;
import com.mutex.common.pagination.ReactivePageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/auth")
@RequiredArgsConstructor
@Slf4j
public class AdminAuthController {

    private final AdminUserRepository adminUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final ReactivePageService reactivePageService;
    private final PublicAuthRateLimitService publicAuthRateLimitService;

    // ── POST /api/admin/auth/login  (public) ──────────────────────────────────
    @PostMapping("/login")
    public Mono<ApiResponse<LoginResponse>> login(
            @Valid @RequestBody LoginRequest req) {
        return publicAuthRateLimitService
                .checkPlatformAdminLogin(req.email())
                .then(adminUserRepository.findByEmail(req.email()))
                .filter(admin -> admin.getActive() == 1)
                .switchIfEmpty(Mono.error(ApiException.unauthorized("Invalid email or password")))
                .flatMap(admin -> {
                    if (!passwordEncoder.matches(req.password(), admin.getPasswordHash())) {
                        return Mono.error(
                                ApiException.unauthorized("Invalid email or password"));
                    }
                    String token = jwtService.generateToken(admin.getId(), admin.getEmail(), "ADMIN");
                    LoginResponse resp = new LoginResponse(token, admin.getId(), admin.getEmail(), admin.getName());
                    log.info("Admin logged in: {}", admin.getEmail());
                    return Mono.just(ApiResponse.success("Login successful", resp));
                });
    }

    // ── GET /api/admin/auth/me  (requires ADMIN JWT) ─────────────────────────
    @GetMapping("/me")
    @PreAuthorize("hasRole('ADMIN')")
    public Mono<ApiResponse<AdminUser>> me(@AuthenticationPrincipal String adminId) {
        return adminUserRepository.findById(adminId)
                .filter(admin -> admin.getActive() == 1)
                .switchIfEmpty(Mono.error(ApiException.notFound("Admin not found")))
                .map(a -> {
                    a.setPasswordHash(null);
                    return ApiResponse.success("ok", a);
                });
    }

    // ── GET /api/admin/auth/users  (list all admins) ─────────────────────────
    @GetMapping("/users")
    @PreAuthorize("hasRole('ADMIN')")
    public Mono<ApiResponse<PageResponse<AdminUser>>> listAdmins(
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
                        "email", "email",
                        "createdBy", "createdBy",
                        "createdAt", "createdAt"),
                "createdAt",
                Sort.Direction.DESC);
        Query query = new Query(Criteria.where("active").is(1));
        if (!spec.search().isBlank()) {
            query.addCriteria(new Criteria().orOperator(
                    Criteria.where("name").regex(spec.searchPattern()),
                    Criteria.where("email").regex(spec.searchPattern()),
                    Criteria.where("createdBy").regex(spec.searchPattern())));
        }
        if (emailVerified != null) {
            query.addCriteria(Criteria.where("emailVerified")
                    .is(emailVerified));
        }
        return reactivePageService.find(query, spec, AdminUser.class)
                .map(result -> result.map(admin -> {
                    admin.setPasswordHash(null);
                    return admin;
                }))
                .map(ApiResponse::success);
    }

    // ── POST /api/admin/auth/users  (add new admin — existing admin only) ────
    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public Mono<ApiResponse<AdminUser>> addAdmin(
            @Valid @RequestBody CreateAdminRequest req,
            @AuthenticationPrincipal String requesterId) {
        return adminUserRepository.findById(requesterId)
                .filter(requester -> requester.getActive() == 1)
                .switchIfEmpty(Mono.error(ApiException.unauthorized("Not an admin")))
                .flatMap(requester ->
                        adminUserRepository.findByEmail(req.email())
                                .flatMap(existing -> Mono.<AdminUser>error(
                                        ApiException.conflict("Email already registered as admin")))
                                .switchIfEmpty(Mono.defer(() -> {
                                    AdminUser newAdmin = AdminUser.builder()
                                            .id(UUID.randomUUID().toString())
                                            .email(req.email())
                                            .passwordHash(passwordEncoder.encode(req.password()))
                                            .name(req.name() != null ? req.name() : req.email())
                                            .createdBy(requester.getId())
                                            .createdAt(LocalDateTime.now())
                                            .build();
                                    return adminUserRepository.save(newAdmin);
                                }))
                )
                .map(saved -> {
                    saved.setPasswordHash(null);
                    return ApiResponse.success("Admin created", saved);
                });
    }

    // ── DELETE /api/admin/auth/users/{id}  (remove admin) ────────────────────
    @DeleteMapping("/users/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Mono<ApiResponse<Void>> removeAdmin(
            @PathVariable String id,
            @AuthenticationPrincipal String requesterId) {
        if (id.equals(requesterId)) {
            return Mono.error(ApiException.badRequest("You cannot remove yourself"));
        }
        return adminUserRepository.findById(id)
                .doOnNext(admin -> {
                    admin.setActive(0);
                    admin.setEmail(admin.getEmail() + "_deleted_" + System.currentTimeMillis());
                })
                .flatMap(adminUserRepository::save)
                .thenReturn(ApiResponse.success("Admin removed", null));
    }

    // ── PUT /api/admin/auth/users/{id}  (update admin) ───────────────────────
    @PutMapping("/users/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Mono<ApiResponse<AdminUser>> updateAdmin(
            @PathVariable String id,
            @Valid @RequestBody UpdateAdminRequest req,
            @AuthenticationPrincipal String requesterId) {
        return adminUserRepository.findById(id)
                .switchIfEmpty(Mono.error(ApiException.notFound("Admin not found")))
                .flatMap(admin -> {
                    if (req.name() != null) admin.setName(req.name());
                    if (req.email() != null && !req.email().equals(admin.getEmail())) {
                        return adminUserRepository.findByEmail(req.email())
                                .flatMap(existing -> Mono.<AdminUser>error(
                                        ApiException.conflict("Email already in use")))
                                .switchIfEmpty(Mono.defer(() -> {
                                    admin.setEmail(req.email());
                                    if (req.password() != null && !req.password().isBlank()) {
                                        admin.setPasswordHash(passwordEncoder.encode(req.password()));
                                    }
                                    return adminUserRepository.save(admin);
                                }));
                    } else {
                        if (req.password() != null && !req.password().isBlank()) {
                            admin.setPasswordHash(passwordEncoder.encode(req.password()));
                        }
                        return adminUserRepository.save(admin);
                    }
                })
                .map(saved -> {
                    saved.setPasswordHash(null);
                    return ApiResponse.success("Admin updated", saved);
                });
    }

    // ── DTOs ──────────────────────────────────────────────────────────────────
    public record LoginRequest(
            @NotBlank
            @Email
            @Size(max = 254)
            String email,
            @NotBlank
            @Size(min = 6, max = 128)
            String password) {
    }

    public record LoginResponse(String token, String id, String email, String name) {
    }

    public record CreateAdminRequest(
            @NotBlank
            @Email
            @Size(max = 254)
            String email,
            @NotBlank
            @Size(min = 6, max = 128)
            String password,
            @NotBlank
            @Size(min = 2, max = 120)
            String name) {
    }

    public record UpdateAdminRequest(
            @Email
            @Size(max = 254)
            String email,
            @Size(min = 6, max = 128)
            String password,
            @Size(min = 2, max = 120)
            String name) {
    }
}
