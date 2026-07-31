package com.mutex.common.email;

public record RenderedEmail(
        String subject,
        String plainText,
        String html) {
}
