package com.mutex.admin;

import com.mutex.auth.service.JwtService;
import com.mutex.common.dto.ApiResponse;
import com.mutex.common.exception.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/auth")
@RequiredArgsConstructor
@Slf4j
public class AdminAuthController {

    private final AdminUserRepository adminUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    // ── POST /api/admin/auth/login  (public) ──────────────────────────────────
    @PostMapping("/login")
    public Mono<ApiResponse<LoginResponse>> login(@RequestBody LoginRequest req) {
        return adminUserRepository.findByEmail(req.email())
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
    public Mono<ApiResponse<AdminUser>> me(@AuthenticationPrincipal String adminId) {
        return adminUserRepository.findById(adminId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Admin not found")))
                .map(a -> ApiResponse.success("ok", a));
    }

    // ── GET /api/admin/auth/users  (list all admins) ─────────────────────────
    @GetMapping("/users")
    public Flux<AdminUser> listAdmins() {
        return adminUserRepository.findAll()
                .map(a -> {
                    a.setPasswordHash(null);
                    return a;
                }); // never leak hashes
    }

    // ── POST /api/admin/auth/users  (add new admin — existing admin only) ────
    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<ApiResponse<AdminUser>> addAdmin(
            @RequestBody CreateAdminRequest req,
            @AuthenticationPrincipal String requesterId) {
        return adminUserRepository.findById(requesterId)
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
                                            .createdBy(requester.getEmail())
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
    public Mono<ApiResponse<AdminUser>> updateAdmin(
            @PathVariable String id,
            @RequestBody UpdateAdminRequest req,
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
    public record LoginRequest(String email, String password) {
    }

    public record LoginResponse(String token, String id, String email, String name) {
    }

    public record CreateAdminRequest(String email, String password, String name) {
    }

    public record UpdateAdminRequest(String email, String password, String name) {
    }
}
