package com.mutex.auth.service;

import com.mutex.common.email.EmailBranding;
import com.mutex.common.email.EmailContent;
import com.mutex.common.email.TenantEmailBrandingService;
import com.mutex.common.util.EmailUtil;
import com.mutex.tenant.model.TenantSettings;
import com.mutex.tenant.service.TenantFrontendUrlService;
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
    private final TenantFrontendUrlService tenantFrontendUrlService;
    private final TenantEmailBrandingService tenantEmailBrandingService;

    @Value("${otp.expiry-minutes:10}")
    private int otpExpiryMinutes;

    @Value("${otp.length:6}")
    private int otpLength;

    private String generateOtp() {
        int bound = (int) Math.pow(10, otpLength);
        return String.format("%0" + otpLength + "d", random.nextInt(bound));
    }

    public Mono<Void> sendOtp(
            String email,
            String purpose,
            TenantSettings tenantSettings) {
        String otp = generateOtp();
        String key = "otp:" + purpose + ":" + email;
        log.info("Generating purpose-scoped OTP");
        return redisTemplate.opsForValue()
                .set(key, otp, Duration.ofMinutes(otpExpiryMinutes))
                .then(tenantEmailBrandingService.resolve(tenantSettings))
                .flatMap(branding -> blockingMail(() ->
                        sendOtpEmail(email, otp, branding)))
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

    public Mono<Void> sendProjectInvitation(
            String email,
            String invitationToken,
            String projectName,
            TenantSettings tenantSettings) {
        String invitationUrl = tenantFrontendUrlService.url(
                tenantSettings.getSubdomain(),
                "/interview/" + invitationToken);
        return tenantEmailBrandingService.resolve(tenantSettings)
                .flatMap(branding -> blockingMail(() ->
                        emailUtil.sendBrandedEmail(
                                email,
                                branding,
                                EmailContent.action(
                                        "Coding challenge invitation: "
                                                + projectName,
                                        "You have been invited to complete "
                                                + projectName + ".",
                                        "Challenge invitation",
                                        "Your coding challenge is ready",
                                        "You have been invited by "
                                                + branding.companyName()
                                                + " to complete a technical "
                                                + "coding challenge.",
                                        "Challenge",
                                        projectName,
                                        "View challenge",
                                        invitationUrl,
                                        "Open the secure link when you are "
                                                + "ready. Your verification "
                                                + "code will be sent only "
                                                + "after you choose Start test."))))
                .then();
    }

    public Mono<Void> sendTenantOnboardingEmail(
            String email,
            String resetToken,
            TenantSettings tenantSettings) {
        String onboardingUrl = tenantFrontendUrlService.url(
                tenantSettings.getSubdomain(),
                "/tenant-admin/onboard?token=" + resetToken);
        return tenantEmailBrandingService.resolve(tenantSettings)
                .flatMap(branding -> blockingMail(() ->
                        emailUtil.sendBrandedEmail(
                                email,
                                branding,
                                EmailContent.action(
                                        "Set up your "
                                                + branding.companyName()
                                                + " administrator account",
                                        "Complete your tenant administrator "
                                                + "account setup.",
                                        "Administrator invitation",
                                        "Welcome to "
                                                + branding.companyName(),
                                        "You have been invited to manage "
                                                + "your organization’s Mutex "
                                                + "workspace as a tenant "
                                                + "administrator.",
                                        "Access level",
                                        "Tenant administrator",
                                        "Set password",
                                        onboardingUrl,
                                        "This secure onboarding link is "
                                                + "intended only for the "
                                                + "recipient of this email."))))
                .then();
    }

    public Mono<Void> sendRecruiterOnboardingEmail(
            String email,
            String resetToken,
            TenantSettings tenantSettings) {
        String onboardingUrl = tenantFrontendUrlService.url(
                tenantSettings.getSubdomain(),
                "/recruiter/onboard?token=" + resetToken);
        return tenantEmailBrandingService.resolve(tenantSettings)
                .flatMap(branding -> blockingMail(() ->
                        emailUtil.sendBrandedEmail(
                                email,
                                branding,
                                EmailContent.action(
                                        "Join "
                                                + branding.companyName()
                                                + " as a recruiter",
                                        "Complete your recruiter account "
                                                + "setup.",
                                        "Recruiter invitation",
                                        "You’re invited to join "
                                                + branding.companyName(),
                                        "Create your password to start "
                                                + "building challenges, "
                                                + "inviting candidates, and "
                                                + "reviewing assessments.",
                                        "Access level",
                                        "Recruiter",
                                        "Set password",
                                        onboardingUrl,
                                        "This secure onboarding link is "
                                                + "intended only for the "
                                                + "recipient of this email."))))
                .then();
    }

    private void sendOtpEmail(
            String to,
            String otp,
            EmailBranding branding) {
        emailUtil.sendBrandedEmail(
                to,
                branding,
                EmailContent.action(
                        branding.companyName()
                                + " interview verification code",
                        "Use this verification code to start your interview.",
                        "Identity verification",
                        "Confirm it’s you",
                        "Enter this one-time code on the challenge page to "
                                + "continue. The code can be used only once.",
                        "Verification code",
                        otp,
                        null,
                        null,
                        "This code expires in "
                                + otpExpiryMinutes
                                + " minutes. Never share it with anyone."));
    }

    private static Mono<Void> blockingMail(Runnable mailAction) {
        return Mono.fromRunnable(mailAction)
                .subscribeOn(Schedulers.boundedElastic())
                .then();
    }
}
