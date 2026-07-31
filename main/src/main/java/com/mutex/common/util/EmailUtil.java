package com.mutex.common.util;

import com.mutex.common.email.BrandedEmailTemplate;
import com.mutex.common.email.EmailBranding;
import com.mutex.common.email.EmailContent;
import com.mutex.common.email.RenderedEmail;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.io.UnsupportedEncodingException;

@Component
@RequiredArgsConstructor
@Slf4j
public class EmailUtil {

    private final JavaMailSender mailSender;

    @Value("${spring.mail.username}")
    private String fromEmail;

    public void sendEmail(String to, String subject, String body) {
        sendBrandedEmail(
                to,
                EmailBranding.platform(),
                EmailContent.notice(
                        subject,
                        subject,
                        subject,
                        body));
    }

    public void sendBrandedEmail(
            String to,
            EmailBranding branding,
            EmailContent content) {
        try {
            RenderedEmail rendered = BrandedEmailTemplate.render(
                    branding,
                    content);
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(
                    message,
                    true,
                    "UTF-8");
            helper.setFrom(
                    requireSingleLine(fromEmail, "Sender email"),
                    requireSingleLine(
                            branding.companyName(),
                            "Sender name"));
            helper.setTo(requireSingleLine(to, "Recipient email"));
            helper.setSubject(rendered.subject());
            helper.setText(rendered.plainText(), rendered.html());
            if (branding.logo() != null
                    && branding.logo().content().length > 0) {
                helper.addInline(
                        BrandedEmailTemplate.LOGO_CONTENT_ID,
                        new ByteArrayResource(
                                branding.logo().content()),
                        branding.logo().contentType());
            }

            mailSender.send(message);
            log.info("Email delivery completed");
        } catch (MessagingException
                 | UnsupportedEncodingException
                 | RuntimeException error) {
            log.error("Email delivery failed: {}", error.getClass().getSimpleName());
            if (error instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new IllegalStateException(
                    "Email message could not be prepared",
                    error);
        }
    }

    private static String requireSingleLine(
            String value,
            String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    fieldName + " is required");
        }
        String normalized = value.trim();
        if (normalized.indexOf('\r') >= 0
                || normalized.indexOf('\n') >= 0) {
            throw new IllegalArgumentException(
                    fieldName + " must be a single line");
        }
        return normalized;
    }
}
