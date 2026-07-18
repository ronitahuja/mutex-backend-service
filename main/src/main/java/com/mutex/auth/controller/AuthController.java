package com.mutex.auth.controller;

import com.mutex.auth.dto.*;
import com.mutex.auth.service.AuthService;
import com.mutex.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Authentication", description = "User authentication and registration")
public class AuthController {
    private final AuthService authService;

    @PostMapping("/signup/practice")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Register a new practice user")
    public Mono<ApiResponse<AuthResponse>> signupPractice(@Valid @RequestBody SignupPracticeRequest request) {
        log.info("Practice user signup: {}", request.email());
        return authService.signupPractice(request)
                .map(resp -> ApiResponse.success("Registration successful", resp));
    }

    @PostMapping("/login/tenant-admin")
    @Operation(summary = "Login as tenant admin")
    public Mono<ApiResponse<LoginResponse>> loginTenantAdmin(@Valid @RequestBody LoginRequest request) {
        return authService.loginTenantAdmin(request)
                .map(resp -> ApiResponse.success("Login successful", resp));
    }

    @PostMapping("/login/practice")
    @Operation(summary = "Login as practice user")
    public Mono<ApiResponse<LoginResponse>> loginPractice(@Valid @RequestBody LoginRequest request) {
        return authService.loginPractice(request)
                .map(resp -> ApiResponse.success("Login successful", resp));
    }

    @PostMapping("/login/recruiter")
    @Operation(summary = "Login as recruiter user")
    public Mono<ApiResponse<LoginResponse>> loginRecruiter(@Valid @RequestBody LoginRequest request) {
        return authService.loginRecruiter(request)
                .map(resp -> ApiResponse.success("Login successful", resp));
    }

    @PostMapping("/verify-email")
    @Operation(summary = "Verify email with OTP and get auth token")
    public Mono<ApiResponse<LoginResponse>> verifyEmail(
            @RequestParam String email,
            @RequestParam String otp,
            @RequestParam(defaultValue = "PRACTICE") String role) {
        return authService.verifyEmail(email, otp, role)
                .map(resp -> ApiResponse.success("Email verified. Welcome to Mutex!", resp));
    }

    @PostMapping("/resend-otp")
    @Operation(summary = "Resend OTP for email verification")
    public Mono<ApiResponse<AuthResponse>> resendOtp(
            @RequestParam String email,
            @RequestParam(defaultValue = "PRACTICE") String role) {
        return authService.resendOtp(email, role)
                .map(resp -> ApiResponse.success("OTP sent", resp));
    }

    @PostMapping("/send-candidate-otp")
    @Operation(summary = "Send OTP to candidate for a specific project")
    public Mono<ApiResponse<AuthResponse>> sendCandidateOtp(
            @RequestParam String email,
            @RequestParam String projectId) {
        return authService.sendCandidateOtp(email, projectId)
                .map(resp -> ApiResponse.success("OTP sent", resp));
    }

    @PostMapping("/login/candidate")
    @Operation(summary = "Login as candidate for an interview project")
    public Mono<ApiResponse<LoginResponse>> loginCandidate(
            @RequestParam String email,
            @RequestParam String otp,
            @RequestParam String projectId) {
        return authService.loginCandidate(email, otp, projectId)
                .map(resp -> ApiResponse.success("Login successful. Interview session started.", resp));
    }

    @GetMapping("/me")
    @Operation(summary = "Get current user info", security = @SecurityRequirement(name = "Bearer Authentication"))
    public Mono<ApiResponse<Object>> getCurrentUser(Authentication authentication) {
        String userId = authentication.getName();
        String role = authentication.getAuthorities().stream()
                .findFirst()
                .map(a -> a.getAuthority().replace("ROLE_", ""))
                .orElse("PRACTICE");
        return authService.getCurrentUser(userId, role)
                .map(user -> ApiResponse.success(user));
    }

    @PutMapping("/me")
    @Operation(summary = "Update current user profile", security = @SecurityRequirement(name = "Bearer Authentication"))
    public Mono<ApiResponse<UserProfile>> updateCurrentUser(
            Authentication authentication,
            @Valid @RequestBody UpdateProfileRequest request) {
        String userId = authentication.getName();
        String role = authentication.getAuthorities().stream()
                .findFirst()
                .map(a -> a.getAuthority().replace("ROLE_", ""))
                .orElse("PRACTICE");
        return authService.updateCurrentUser(userId, role, request.name())
                .map(user -> ApiResponse.success("Profile updated", user));
    }
}
