package com.mutex.common.util;

import com.mutex.common.email.EmailBranding;
import com.mutex.common.email.EmailContent;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EmailUtilTest {

    @Test
    void sendsMultipartAlternativeHtmlAndPlainText() throws Exception {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        MimeMessage mimeMessage = new MimeMessage(
                Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);
        EmailUtil emailUtil = new EmailUtil(mailSender);
        ReflectionTestUtils.setField(
                emailUtil,
                "fromEmail",
                "notifications@mutex.com");

        emailUtil.sendBrandedEmail(
                "candidate@example.com",
                new EmailBranding("Acme", "#2563EB", null),
                EmailContent.action(
                        "Challenge invitation",
                        "Your challenge is ready",
                        "Invitation",
                        "Ready to begin",
                        "Complete your assessment.",
                        "Challenge",
                        "Backend",
                        "Open challenge",
                        "https://acme.mutex.com/interview/token",
                        "Secure link"));

        verify(mailSender).send(mimeMessage);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        mimeMessage.writeTo(output);
        String rawMessage = output.toString(StandardCharsets.UTF_8);

        assertTrue(rawMessage.contains("multipart/alternative"));
        assertTrue(rawMessage.contains("text/plain"));
        assertTrue(rawMessage.contains("text/html"));
        assertTrue(rawMessage.contains("Challenge invitation"));
        assertTrue(rawMessage.contains("notifications@mutex.com"));
    }
}
