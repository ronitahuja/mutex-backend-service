package com.mutex.terminal.controller;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreviewProxyControllerTest {

    @Test
    void stripsMutexCredentialsAndHopByHopHeadersBeforeProxying() {
        HttpHeaders source = new HttpHeaders();
        source.setBearerAuth("candidate-jwt");
        source.set(HttpHeaders.COOKIE, "session=secret");
        source.set(HttpHeaders.CONNECTION, "keep-alive");
        source.set("Proxy-Authorization", "proxy-secret");
        source.setAccept(List.of(MediaType.TEXT_HTML));

        HttpHeaders forwarded =
                PreviewProxyController.forwardRequestHeaders(source);

        assertNull(forwarded.getFirst(HttpHeaders.AUTHORIZATION));
        assertNull(forwarded.getFirst(HttpHeaders.COOKIE));
        assertNull(forwarded.getFirst(HttpHeaders.CONNECTION));
        assertNull(forwarded.getFirst("Proxy-Authorization"));
        assertEquals(List.of(MediaType.TEXT_HTML), forwarded.getAccept());
    }

    @Test
    void previewUsesOnlyServerApprovedApplicationPorts() {
        assertTrue(PreviewProxyController.isAllowedPreviewPort(3000));
        assertTrue(PreviewProxyController.isAllowedPreviewPort(4200));
        assertTrue(PreviewProxyController.isAllowedPreviewPort(5173));
        assertTrue(PreviewProxyController.isAllowedPreviewPort(8080));
        assertFalse(PreviewProxyController.isAllowedPreviewPort(22));
        assertFalse(PreviewProxyController.isAllowedPreviewPort(27017));
    }
}
