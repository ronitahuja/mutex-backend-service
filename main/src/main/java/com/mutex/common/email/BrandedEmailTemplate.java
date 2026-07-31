package com.mutex.common.email;

import org.springframework.web.util.HtmlUtils;

import java.util.ArrayList;
import java.util.List;

public final class BrandedEmailTemplate {
    public static final String LOGO_CONTENT_ID = "tenant-logo";

    private BrandedEmailTemplate() {
    }

    public static RenderedEmail render(
            EmailBranding branding,
            EmailContent content) {
        EmailBranding safeBranding = branding == null
                ? EmailBranding.platform()
                : branding;
        String subject = singleLine(content.subject(), "Mutex notification");
        String companyName = safeBranding.companyName();
        String themeColor = safeBranding.themeColor();
        String logoSource = safeBranding.logo() == null
                ? null
                : safeBranding.logo().content().length > 0
                        ? "cid:" + LOGO_CONTENT_ID
                        : safeBranding.logo().externalUrl();
        String logo = !hasText(logoSource)
                ? ""
                : """
                        <img src="%s" width="44" height="44"
                             alt="%s logo"
                             style="display:block;width:44px;height:44px;max-width:44px;object-fit:contain;border:0;border-radius:10px;">
                        """.formatted(
                        escape(logoSource),
                        escape(companyName));
        String detail = hasText(content.detailValue())
                ? """
                        <tr>
                          <td style="padding:0 40px 28px 40px;">
                            <table role="presentation" width="100%%" cellspacing="0" cellpadding="0"
                                   style="border-collapse:separate;background:#f8fafc;border:1px solid #e2e8f0;border-radius:14px;">
                              <tr>
                                <td style="padding:18px 20px;">
                                  <div style="font-size:12px;line-height:18px;font-weight:700;letter-spacing:.08em;text-transform:uppercase;color:#64748b;">%s</div>
                                  <div style="padding-top:5px;font-size:18px;line-height:26px;font-weight:700;color:#0f172a;">%s</div>
                                </td>
                              </tr>
                            </table>
                          </td>
                        </tr>
                        """.formatted(
                        escape(defaultText(content.detailLabel(), "Details")),
                        escape(content.detailValue()))
                : "";
        String action = hasText(content.actionLabel())
                && hasText(content.actionUrl())
                ? """
                        <tr>
                          <td style="padding:0 40px 30px 40px;">
                            <table role="presentation" cellspacing="0" cellpadding="0" style="border-collapse:separate;">
                              <tr>
                                <td bgcolor="%s" style="border-radius:10px;background:%s;">
                                  <a href="%s"
                                     style="display:inline-block;padding:14px 22px;font-family:Arial,sans-serif;font-size:15px;line-height:20px;font-weight:700;color:#ffffff;text-decoration:none;border-radius:10px;">
                                    %s
                                  </a>
                                </td>
                              </tr>
                            </table>
                          </td>
                        </tr>
                        <tr>
                          <td style="padding:0 40px 30px 40px;">
                            <div style="font-size:12px;line-height:18px;color:#64748b;">If the button does not work, copy and paste this link into your browser:</div>
                            <div style="padding-top:6px;font-size:12px;line-height:18px;word-break:break-all;">
                              <a href="%s" style="color:%s;text-decoration:underline;">%s</a>
                            </div>
                          </td>
                        </tr>
                        """.formatted(
                        themeColor,
                        themeColor,
                        escape(content.actionUrl()),
                        escape(content.actionLabel()),
                        escape(content.actionUrl()),
                        themeColor,
                        escape(content.actionUrl()))
                : "";
        String footnote = hasText(content.footnote())
                ? """
                        <tr>
                          <td style="padding:0 40px 32px 40px;">
                            <div style="padding:14px 16px;border-left:3px solid %s;background:#f8fafc;font-size:13px;line-height:20px;color:#475569;">%s</div>
                          </td>
                        </tr>
                        """.formatted(
                        themeColor,
                        escape(content.footnote()))
                : "";
        String html = """
                <!doctype html>
                <html lang="en">
                  <head>
                    <meta charset="utf-8">
                    <meta name="viewport" content="width=device-width,initial-scale=1">
                    <meta name="color-scheme" content="light">
                    <title>%s</title>
                    <style>
                      @media only screen and (max-width:620px) {
                        .email-shell { width:100%% !important; border-radius:0 !important; }
                        .email-pad { padding-left:24px !important; padding-right:24px !important; }
                      }
                    </style>
                  </head>
                  <body style="margin:0;padding:0;background:#f1f5f9;color:#0f172a;">
                    <div style="display:none;max-height:0;overflow:hidden;opacity:0;color:transparent;">%s</div>
                    <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="border-collapse:collapse;background:#f1f5f9;">
                      <tr>
                        <td align="center" style="padding:32px 12px;">
                          <table role="presentation" width="600" cellspacing="0" cellpadding="0"
                                 class="email-shell"
                                 style="width:600px;max-width:600px;border-collapse:separate;background:#ffffff;border:1px solid #e2e8f0;border-radius:20px;overflow:hidden;box-shadow:0 18px 50px rgba(15,23,42,.08);">
                            <tr><td height="6" style="height:6px;background:%s;font-size:0;line-height:0;">&nbsp;</td></tr>
                            <tr>
                              <td class="email-pad" style="padding:28px 40px 24px 40px;">
                                <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="border-collapse:collapse;">
                                  <tr>
                                    <td width="54" valign="middle">%s</td>
                                    <td valign="middle">
                                      <div style="font-family:Arial,sans-serif;font-size:18px;line-height:24px;font-weight:800;color:#0f172a;">%s</div>
                                      <div style="font-family:Arial,sans-serif;font-size:12px;line-height:18px;color:#64748b;">Technical assessment platform</div>
                                    </td>
                                  </tr>
                                </table>
                              </td>
                            </tr>
                            <tr>
                              <td class="email-pad" style="padding:8px 40px 18px 40px;font-family:Arial,sans-serif;">
                                <div style="font-size:12px;line-height:18px;font-weight:800;letter-spacing:.1em;text-transform:uppercase;color:%s;">%s</div>
                                <h1 style="margin:10px 0 0 0;font-size:30px;line-height:38px;letter-spacing:-.02em;color:#0f172a;">%s</h1>
                              </td>
                            </tr>
                            <tr>
                              <td class="email-pad" style="padding:0 40px 28px 40px;font-family:Arial,sans-serif;font-size:16px;line-height:26px;color:#475569;">%s</td>
                            </tr>
                            %s
                            %s
                            %s
                            <tr>
                              <td class="email-pad" style="padding:24px 40px;background:#0f172a;font-family:Arial,sans-serif;">
                                <div style="font-size:12px;line-height:18px;color:#cbd5e1;">Sent by %s through Mutex.</div>
                                <div style="padding-top:4px;font-size:11px;line-height:17px;color:#94a3b8;">This is an automated service email. Please do not share secure links or verification codes.</div>
                              </td>
                            </tr>
                          </table>
                        </td>
                      </tr>
                    </table>
                  </body>
                </html>
                """.formatted(
                escape(subject),
                escape(defaultText(content.preheader(), subject)),
                themeColor,
                logo,
                escape(companyName),
                themeColor,
                escape(defaultText(content.eyebrow(), "Notification")),
                escape(defaultText(content.heading(), subject)),
                paragraphs(content.message()),
                detail,
                action,
                footnote,
                escape(companyName));

        return new RenderedEmail(
                subject,
                plainText(safeBranding, content),
                html);
    }

    private static String plainText(
            EmailBranding branding,
            EmailContent content) {
        List<String> sections = new ArrayList<>();
        sections.add(defaultText(content.heading(), content.subject()));
        if (hasText(content.message())) {
            sections.add(content.message().trim());
        }
        if (hasText(content.detailValue())) {
            sections.add(defaultText(content.detailLabel(), "Details")
                    + ": "
                    + content.detailValue().trim());
        }
        if (hasText(content.actionUrl())) {
            sections.add(defaultText(content.actionLabel(), "Open")
                    + ": "
                    + content.actionUrl().trim());
        }
        if (hasText(content.footnote())) {
            sections.add(content.footnote().trim());
        }
        sections.add("Sent by " + branding.companyName() + " through Mutex.");
        return String.join("\n\n", sections);
    }

    private static String paragraphs(String value) {
        if (!hasText(value)) {
            return "";
        }
        String[] lines = value.trim().split("\\R+");
        StringBuilder html = new StringBuilder();
        for (String line : lines) {
            if (!line.isBlank()) {
                html.append("<p style=\"margin:0 0 12px 0;\">")
                        .append(escape(line.trim()))
                        .append("</p>");
            }
        }
        return html.toString();
    }

    private static String escape(String value) {
        return HtmlUtils.htmlEscape(value == null ? "" : value);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String defaultText(String value, String fallback) {
        return hasText(value) ? value.trim() : fallback;
    }

    private static String singleLine(String value, String fallback) {
        String normalized = defaultText(value, fallback)
                .replace('\r', ' ')
                .replace('\n', ' ')
                .trim();
        return normalized.length() > 180
                ? normalized.substring(0, 180)
                : normalized;
    }
}
