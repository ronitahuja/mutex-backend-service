package com.mutex.common.email;

import com.mutex.tenant.model.TenantSettings;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BrandedEmailTemplateTest {

    @Test
    void rendersTenantIdentityThemeLogoAndResponsiveAction() {
        EmailBranding branding = new EmailBranding(
                "Acme Labs",
                "#2563EB",
                new EmailBranding.InlineLogo(
                        new byte[] {1, 2, 3},
                        "image/png"));
        EmailContent content = EmailContent.action(
                "Challenge invitation",
                "Your challenge is ready",
                "Challenge invitation",
                "Build the API",
                "Complete the challenge when you are ready.",
                "Challenge",
                "Backend assessment",
                "View challenge",
                "https://acme.mutex.com/interview/token",
                "This secure link is for you.");

        RenderedEmail rendered = BrandedEmailTemplate.render(
                branding,
                content);

        assertTrue(rendered.html().contains("Acme Labs"));
        assertTrue(rendered.html().contains("#2563EB"));
        assertTrue(rendered.html().contains(
                "cid:" + BrandedEmailTemplate.LOGO_CONTENT_ID));
        assertTrue(rendered.html().contains(
                "https://acme.mutex.com/interview/token"));
        assertTrue(rendered.html().contains(
                "@media only screen and (max-width:620px)"));
        assertTrue(rendered.plainText().contains(
                "View challenge: https://acme.mutex.com/interview/token"));
    }

    @Test
    void escapesUntrustedTenantAndMessageContent() {
        EmailBranding branding = new EmailBranding(
                "<img src=x onerror=alert(1)>",
                "#E11D48",
                null);
        EmailContent content = EmailContent.notice(
                "Notice\r\nBcc: attacker@example.com",
                "Preview",
                "<script>alert('x')</script>",
                "Hello <b>candidate</b> & goodbye.");

        RenderedEmail rendered = BrandedEmailTemplate.render(
                branding,
                content);

        assertFalse(rendered.html().contains("<script>"));
        assertFalse(rendered.html().contains("<img src=x"));
        assertFalse(rendered.html().contains("<b>candidate</b>"));
        assertTrue(rendered.html().contains("&lt;script&gt;"));
        assertTrue(rendered.html().contains("&lt;b&gt;candidate&lt;/b&gt;"));
        assertFalse(rendered.subject().contains("\n"));
        assertFalse(rendered.subject().contains("\r"));
    }

    @Test
    void fallsBackToPlatformThemeForUnsupportedColor() {
        RenderedEmail rendered = BrandedEmailTemplate.render(
                new EmailBranding(
                        "Acme",
                        "red; background:url(javascript:alert(1))",
                        null),
                EmailContent.notice(
                        "Notice",
                        "Notice",
                        "Notice",
                        "Message"));

        assertTrue(rendered.html().contains(
                TenantSettings.DEFAULT_THEME_COLOR));
        assertFalse(rendered.html().contains("javascript:"));
    }
}
