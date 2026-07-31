package com.mutex.common.email;

public record EmailContent(
        String subject,
        String preheader,
        String eyebrow,
        String heading,
        String message,
        String detailLabel,
        String detailValue,
        String actionLabel,
        String actionUrl,
        String footnote) {

    public static EmailContent action(
            String subject,
            String preheader,
            String eyebrow,
            String heading,
            String message,
            String detailLabel,
            String detailValue,
            String actionLabel,
            String actionUrl,
            String footnote) {
        return new EmailContent(
                subject,
                preheader,
                eyebrow,
                heading,
                message,
                detailLabel,
                detailValue,
                actionLabel,
                actionUrl,
                footnote);
    }

    public static EmailContent notice(
            String subject,
            String preheader,
            String heading,
            String message) {
        return new EmailContent(
                subject,
                preheader,
                "Notification",
                heading,
                message,
                null,
                null,
                null,
                null,
                null);
    }
}
