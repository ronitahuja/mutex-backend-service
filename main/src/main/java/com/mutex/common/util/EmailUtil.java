package com.mutex.common.util;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class EmailUtil {

    private final JavaMailSender mailSender;

    @Value("${spring.mail.username}")
    private String fromEmail;

    /**
     * Sends a generic email.
     *
     * @param to      The recipient email address
     * @param subject The email subject
     * @param body    The email body text
     */
    public void sendEmail(String to, String subject, String body) {
        log.info("===========================================");
        log.info("SENDING EMAIL TO: {}", to);
        log.info("SUBJECT: {}", subject);
        log.debug("BODY:\n{}", body);
        log.info("===========================================");

        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(fromEmail);
            message.setTo(to);
            message.setSubject(subject);
            message.setText(body);
            
            mailSender.send(message);
            log.info("Email successfully sent to {}", to);
        } catch (Exception e) {
            log.error("Failed to send email to {}: {}", to, e.getMessage());
            log.warn("Could not send real email. Please use the development logs above to continue testing.");
        }
    }
}
