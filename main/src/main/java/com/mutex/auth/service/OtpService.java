package com.mutex.auth.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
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
    private final JavaMailSender mailSender;
    @Value("${otp.expiry-minutes:10}")
    private int otpExpiryMinutes;

    @Value("${otp.length:6}")
    private int otpLength;

    @Value("${spring.mail.username}")
    private String fromEmail;

    private String generateOtp() {
        int bound = (int) Math.pow(10, otpLength);
        return String.format("%0" + otpLength + "d", random.nextInt(bound));
    }

    public Mono<Void> sendOtp(String email, String purpose) {
        String otp = generateOtp();
        String key = "otp:" + purpose + ":" + email;
        log.info("Sending OTP to {} for purpose: {}", email, purpose);
        return redisTemplate.opsForValue()
                .set(key, otp, Duration.ofMinutes(otpExpiryMinutes))
                .then(Mono.fromRunnable(() -> sendEmail(email, otp, purpose))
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
            log.info("===========================================");
            log.info("DEVELOPMENT INVITATION for {}: Project {}", email, projectName);
            log.info("Link: http://localhost:5173/interview/{}", projectId);
            log.info("===========================================");

            try {
                SimpleMailMessage message = new SimpleMailMessage();
                message.setFrom(fromEmail);
                message.setTo(email);
                message.setSubject("You're invited to a coding challenge: " + projectName);
                message.setText(
                        "Hello!\n\n" +
                                "You have been invited to complete a coding challenge: " + projectName + ".\n\n" +
                                "Please click the link below to start:\n" +
                                "http://localhost:5173/interview/" + projectId + "\n\n" +
                                "Good luck!\n\n" +
                                "- Mutex Team"
                );
                mailSender.send(message);
                log.info("Invitation email sent to {}", email);
            } catch (Exception e) {
                log.error("Failed to send invitation email to {}: {}", email, e.getMessage());
                log.warn("Could not send real email. Please use the link logged above to continue testing.");
            }
        }).subscribeOn(Schedulers.boundedElastic()).then();
    }

    private void sendEmail(String to, String otp, String purpose) {
        // ALWAYS log OTP in development mode so you can easily test without real email!
        log.info("===========================================");
        log.info("DEVELOPMENT OTP for {}: {}", to, otp);
        log.info("===========================================");

        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(fromEmail);
            message.setTo(to);
            message.setSubject("Mutex - Your OTP for " + purpose);
            message.setText(
                    "Your OTP is: " + otp + "\n\n" +
                            "This OTP expires in " + otpExpiryMinutes + " minutes.\n\n" +
                            "Do not share this OTP with anyone.\n\n" +
                            "- Mutex Team"
            );
            mailSender.send(message);
            log.info("OTP email sent to {}", to);
        } catch (Exception e) {
            log.error("Failed to send OTP email to {}: {}", to, e.getMessage());
            log.warn("Could not send real email. Please use the DEVELOPMENT OTP logged above to continue testing.");
        }
    }
}
