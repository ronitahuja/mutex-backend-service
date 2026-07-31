package com.mutex.config;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CorsConfigTest {
    @Test
    void parsesExplicitOriginsAndRemovesDuplicates() {
        assertEquals(
                List.of(
                        "http://localhost:5173",
                        "https://app.example.com",
                        "https://*.mutex.dev"),
                CorsConfig.parseAllowedOriginPatterns(
                        "http://localhost:5173, "
                                + "https://app.example.com,"
                                + "http://localhost:5173,"
                                + "https://*.mutex.dev"));
    }

    @Test
    void rejectsAnUnrestrictedWildcard() {
        assertThrows(
                IllegalStateException.class,
                () -> CorsConfig.parseAllowedOriginPatterns("*"));
    }

    @Test
    void rejectsOriginsWithPathsOrUnsupportedSchemes() {
        assertThrows(
                IllegalStateException.class,
                () -> CorsConfig.parseAllowedOriginPatterns(
                        "https://app.example.com/api"));
        assertThrows(
                IllegalStateException.class,
                () -> CorsConfig.parseAllowedOriginPatterns(
                        "file://local-app"));
    }
}
