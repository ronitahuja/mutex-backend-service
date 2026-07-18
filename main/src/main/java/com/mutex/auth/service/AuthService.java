package com.mutex.auth.service;

import com.mutex.auth.dto.*;
import com.mutex.auth.model.PracticeUser;
import com.mutex.auth.model.RecruiterUser;
import com.mutex.auth.model.TenantUser;
import com.mutex.auth.model.UserRole;
import com.mutex.auth.repository.PracticeUserRepository;
import com.mutex.auth.repository.RecruiterUserRepository;
import com.mutex.auth.repository.TenantUserRepository;
import com.mutex.common.exception.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthService {
    private final PracticeUserRepository practiceUserRepository;
    private final RecruiterUserRepository recruiterUserRepository;
    private final TenantUserRepository tenantUserRepository;
    private final com.mutex.recruiter.repository.ProjectAccessRepository projectAccessRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final OtpService otpService;

    public Mono<AuthResponse> signupPractice(SignupPracticeRequest request) {
        return practiceUserRepository.findByEmail(request.email())
                .flatMap(existingUser -> {
                    if (existingUser.isEmailVerified()) {
                        return Mono.error(ApiException.conflict("Email already registered"));
                    }
                    existingUser.setName(request.name());
                    existingUser.setPasswordHash(passwordEncoder.encode(request.password()));
                    existingUser.setCollege(request.college());
                    existingUser.setDob(request.dob());
                    existingUser.setPassoutYear(request.passoutYear());
                    existingUser.setCurrentCompany(request.currentCompany());
                    existingUser.setLinkedinProfile(request.linkedinProfile());
                    existingUser.setUpdatedAt(LocalDateTime.now());
                    return practiceUserRepository.save(existingUser);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    PracticeUser user = PracticeUser.builder()
                            .name(request.name())
                            .email(request.email())
                            .passwordHash(passwordEncoder.encode(request.password()))
                            .college(request.college())
                            .dob(request.dob())
                            .passoutYear(request.passoutYear())
                            .currentCompany(request.currentCompany())
                            .linkedinProfile(request.linkedinProfile())
                            .role(UserRole.PRACTICE)
                            .emailVerified(false)
                            .createdAt(LocalDateTime.now())
                            .updatedAt(LocalDateTime.now())
                            .build();
                    return practiceUserRepository.save(user);
                }))
                .flatMap(savedUser -> otpService.sendOtp(savedUser.getEmail(), "email-verification")
                        .thenReturn(new AuthResponse("Registration successful. Please verify your email with the OTP sent.", true)));
    }

    public Mono<LoginResponse> loginTenantAdmin(LoginRequest request) {
        return tenantUserRepository.findByEmail(request.email())
                .switchIfEmpty(Mono.error(ApiException.unauthorized("Invalid email or password")))
                .flatMap(user -> {
                    if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
                        return Mono.error(ApiException.unauthorized("Invalid email or password"));
                    }
                    if (!user.isEmailVerified()) {
                        return Mono.error(ApiException.unauthorized("Please verify your email first"));
                    }
                    String token = jwtService.generateToken(user.getId(), user.getEmail(), user.getRole().name());
                    return Mono.just(new LoginResponse(token, user.getId(), user.getEmail(),
                            user.getName(), user.getRole().name(), user.isEmailVerified()));
                });
    }

    public Mono<LoginResponse> loginPractice(LoginRequest request) {
        return practiceUserRepository.findByEmail(request.email())
                .switchIfEmpty(Mono.error(ApiException.unauthorized("Invalid email or password")))
                .flatMap(user -> {
                    if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
                        return Mono.error(ApiException.unauthorized("Invalid email or password"));
                    }
                    if (!user.isEmailVerified()) {
                        return Mono.error(ApiException.unauthorized("Please verify your email first"));
                    }
                    String token = jwtService.generateToken(user.getId(), user.getEmail(), user.getRole().name());
                    return Mono.just(new LoginResponse(token, user.getId(), user.getEmail(),
                            user.getName(), user.getRole().name(), user.isEmailVerified()));
                });
    }

    public Mono<LoginResponse> loginRecruiter(LoginRequest request) {
        return recruiterUserRepository.findByCompanyEmail(request.email())
                .switchIfEmpty(Mono.error(ApiException.unauthorized("Invalid email or password")))
                .flatMap(user -> {
                    if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
                        return Mono.error(ApiException.unauthorized("Invalid email or password"));
                    }
                    if (!user.isEmailVerified()) {
                        return Mono.error(ApiException.unauthorized("Please verify your email first"));
                    }
                    String token = jwtService.generateToken(user.getId(), user.getCompanyEmail(), user.getRole().name());
                    return Mono.just(new LoginResponse(token, user.getId(), user.getCompanyEmail(),
                            user.getName(), user.getRole().name(), user.isEmailVerified()));
                });
    }

    public Mono<LoginResponse> verifyEmail(String email, String otp, String role) {
        return otpService.verifyOtp(email, otp, "email-verification")
                .flatMap(valid -> {
                    if (!valid) {
                        return Mono.error(ApiException.badRequest("Invalid or expired OTP"));
                    }
                    if ("RECRUITER".equals(role)) {
                        return recruiterUserRepository.findByCompanyEmail(email)
                                .switchIfEmpty(Mono.error(ApiException.notFound("User not found")))
                                .flatMap(user -> {
                                    user.setEmailVerified(true);
                                    user.setUpdatedAt(LocalDateTime.now());
                                    return recruiterUserRepository.save(user);
                                })
                                .map(user -> {
                                    String token = jwtService.generateToken(user.getId(), user.getCompanyEmail(), user.getRole().name());
                                    return new LoginResponse(token, user.getId(), user.getCompanyEmail(), user.getName(), user.getRole().name(), true);
                                });
                    } else {
                        return practiceUserRepository.findByEmail(email)
                                .switchIfEmpty(Mono.error(ApiException.notFound("User not found")))
                                .flatMap(user -> {
                                    user.setEmailVerified(true);
                                    user.setUpdatedAt(LocalDateTime.now());
                                    return practiceUserRepository.save(user);
                                })
                                .map(user -> {
                                    String token = jwtService.generateToken(user.getId(), user.getEmail(), user.getRole().name());
                                    return new LoginResponse(token, user.getId(), user.getEmail(), user.getName(), user.getRole().name(), true);
                                });
                    }
                });
    }

    public Mono<AuthResponse> resendOtp(String email, String role) {
        String purpose = "email-verification";
        return otpService.sendOtp(email, purpose)
                .thenReturn(new AuthResponse("OTP resent successfully.", true));
    }

    public Mono<AuthResponse> sendCandidateOtp(String email, String recruiterProjectId) {
        String purpose = "project-access:" + recruiterProjectId;
        return otpService.sendOtp(email, purpose)
                .thenReturn(new AuthResponse("OTP sent successfully.", true));
    }

    public Mono<LoginResponse> loginCandidate(String email, String otp, String recruiterProjectId) {
        String purpose = "project-access:" + recruiterProjectId;
        return otpService.verifyOtp(email, otp, purpose)
                .flatMap(valid -> {
                    if (!valid) {
                        return Mono.error(ApiException.badRequest("Invalid or expired OTP"));
                    }
                    return projectAccessRepository.findByRecruiterProjectIdAndUserEmail(recruiterProjectId, email)
                            .switchIfEmpty(Mono.error(ApiException.forbidden("You do not have access to this project")))
                            .flatMap(access -> {
                                if (access.getActive() != 1) {
                                    return Mono.error(ApiException.forbidden("Access has been revoked"));
                                }
                                if (access.getStartedAt() == null) {
                                    access.setStartedAt(LocalDateTime.now());
                                }
                                access.setOtpVerified(true);
                                return projectAccessRepository.save(access)
                                        .map(savedAccess -> {
                                            String token = jwtService.generateToken(email, email, "CANDIDATE");
                                            return new LoginResponse(token, email, email, email, "CANDIDATE", true);
                                        });
                            });
                });
    }

    public Mono<UserProfile> getCurrentUser(String userId, String role) {
        if ("CANDIDATE".equals(role)) {
            return Mono.just(new CandidateProfileResponse(userId, userId, role));
        }
        if ("RECRUITER".equals(role)) {
            return recruiterUserRepository.findById(userId)
                    .switchIfEmpty(Mono.error(ApiException.notFound("User not found")))
                    .map(user -> new RecruiterProfileResponse(
                            user.getId(),
                            user.getCompanyEmail(),
                            user.getName(),
                            user.getCompanyName(),
                            user.getCompanyWebsite(),
                            user.getRole().name(),
                            user.isEmailVerified()
                    ));
        } else {
            return practiceUserRepository.findById(userId)
                    .switchIfEmpty(Mono.error(ApiException.notFound("User not found")))
                    .map(user -> new PracticeProfileResponse(
                            user.getId(),
                            user.getEmail(),
                            user.getName(),
                            user.getCollege(),
                            user.getDob(),
                            user.getPassoutYear(),
                            user.getCurrentCompany(),
                            user.getLinkedinProfile(),
                            user.getRole().name(),
                            user.isEmailVerified()
                    ));
        }
    }

    public Mono<UserProfile> updateCurrentUser(String userId, String role, String name) {
        if ("RECRUITER".equals(role)) {
            return recruiterUserRepository.findById(userId)
                    .switchIfEmpty(Mono.error(ApiException.notFound("User not found")))
                    .flatMap(user -> {
                        user.setName(name);
                        user.setUpdatedAt(LocalDateTime.now());
                        return recruiterUserRepository.save(user);
                    })
                    .map(user -> new RecruiterProfileResponse(
                            user.getId(),
                            user.getCompanyEmail(),
                            user.getName(),
                            user.getCompanyName(),
                            user.getCompanyWebsite(),
                            user.getRole().name(),
                            user.isEmailVerified()
                    ));
        }
        if ("PRACTICE".equals(role)) {
            return practiceUserRepository.findById(userId)
                    .switchIfEmpty(Mono.error(ApiException.notFound("User not found")))
                    .flatMap(user -> {
                        user.setName(name);
                        user.setUpdatedAt(LocalDateTime.now());
                        return practiceUserRepository.save(user);
                    })
                    .map(user -> new PracticeProfileResponse(
                            user.getId(),
                            user.getEmail(),
                            user.getName(),
                            user.getCollege(),
                            user.getDob(),
                            user.getPassoutYear(),
                            user.getCurrentCompany(),
                            user.getLinkedinProfile(),
                            user.getRole().name(),
                            user.isEmailVerified()
                    ));
        }
        return Mono.error(ApiException.forbidden("Profile updates are not available for this role"));
    }
}
