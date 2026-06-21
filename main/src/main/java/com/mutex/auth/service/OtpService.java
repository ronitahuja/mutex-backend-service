package com.mutex.auth.service;

import com.mutex.common.util.EmailUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.security.SecureRandom;
import java.time.Duration;

@Service
@RequiredArgsConstructor
@Slf4j
public class OtpService {
    private static final SecureRandom random = new SecureRandom();
    private final ReactiveRedisTemplate<String, Object> redisTemplate;
    private final EmailUtil emailUtil;

    @Value("${otp.expiry-minutes:10}")
    private int otpExpiryMinutes;

    @Value("${otp.length:6}")
    private int otpLength;

    @Value("${app.base-url:http://localhost:5173}")
    private String baseUrl;

    private String generateOtp() {
        int bound = (int) Math.pow(10, otpLength);
        return String.format("%0" + otpLength + "d", random.nextInt(bound));
    }

    public Mono<Void> sendOtp(String email, String purpose) {
        String otp = generateOtp();
        String key = "otp:" + purpose + ":" + email;
        log.info("Generating OTP to {} for purpose: {}", email, purpose);
        return redisTemplate.opsForValue()
                .set(key, otp, Duration.ofMinutes(otpExpiryMinutes))
                .then(Mono.fromRunnable(() -> sendOtpEmail(email, otp, purpose))
                        .subscribeOn(Schedulers.boundedElastic()))
                .then();
    }

    public Mono<Boolean> verifyOtp(String email, String otp, String purpose) {
        String key = "otp:" + purpose + ":" + email;
        return redisTemplate.opsForValue().get(key)
                .map(storedOtp -> storedOtp.toString().equals(otp))
                .defaultIfEmpty(false)
                .flatMap(valid -> {
                    if (valid) {
                        return redisTemplate.delete(key).thenReturn(true);
                    }
                    return Mono.just(false);
                });
    }

    public Mono<Void> sendProjectInvitation(String email, String projectId, String projectName) {
        return Mono.fromRunnable(() -> {
            String subject = "You're invited to a coding challenge: " + projectName;
            String text = "Hello!\n\n" +
                    "You have been invited to complete a coding challenge: " + projectName + ".\n\n" +
                    "Please click the link below to start:\n" +
                    baseUrl + "/interview/" + projectId + "\n\n" +
                    "Good luck!\n\n" +
                    "- Mutex Team";

            emailUtil.sendEmail(email, subject, text);
        }).subscribeOn(Schedulers.boundedElastic()).then();
    }

    public Mono<Void> sendTenantOnboardingEmail(String email, String resetToken) {
        return Mono.fromRunnable(() -> {
            String subject = "Welcome to Mutex - Set your password";
            String text = "Hello!\n\n" +
                    "You have been added as a Tenant Admin on Mutex.\n\n" +
                    "Please click the link below to set your password and get onboarded:\n" +
                    baseUrl + "/tenant-admin/onboard?token=" + resetToken + "\n\n" +
                    "Welcome aboard!\n\n" +
                    "- Mutex Team";
            emailUtil.sendEmail(email, subject, text);
        }).subscribeOn(Schedulers.boundedElastic()).then();
    }

    private void sendOtpEmail(String to, String otp, String purpose) {
        String subject = "Mutex - Your OTP for " + purpose;
        String text = "Your OTP is: " + otp + "\n\n" +
                "This OTP expires in " + otpExpiryMinutes + " minutes.\n\n" +
                "Do not share this OTP with anyone.\n\n" +
                "- Mutex Team";

        emailUtil.sendEmail(to, subject, text);
    }
}
