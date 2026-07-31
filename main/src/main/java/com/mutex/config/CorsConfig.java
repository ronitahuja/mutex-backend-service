package com.mutex.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

@Configuration
public class CorsConfig {
    private static final Pattern TRUSTED_ORIGIN_PATTERN = Pattern.compile(
            "^https?://(?:\\*\\.)?[A-Za-z0-9.-]+(?::[0-9]{1,5})?$");

    private final List<String> allowedOriginPatterns;

    public CorsConfig(
            @Value("${app.cors.allowed-origin-patterns}") String configuredOrigins) {
        this.allowedOriginPatterns = parseAllowedOriginPatterns(
                configuredOrigins);
    }

    List<String> allowedOriginPatterns() {
        return allowedOriginPatterns;
    }

    static List<String> parseAllowedOriginPatterns(String configuredOrigins) {
        if (configuredOrigins == null || configuredOrigins.isBlank()) {
            throw new IllegalStateException(
                    "At least one trusted CORS origin must be configured");
        }

        List<String> origins = Arrays.stream(configuredOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .distinct()
                .toList();

        if (origins.isEmpty()
                || origins.stream().anyMatch(
                        origin -> !TRUSTED_ORIGIN_PATTERN.matcher(origin)
                                .matches())) {
            throw new IllegalStateException(
                    "CORS origins must be explicit http(s) origins "
                            + "with an optional host wildcard");
        }
        return origins;
    }

    @Bean
    public org.springframework.web.cors.reactive.CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(allowedOriginPatterns);
        config.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
