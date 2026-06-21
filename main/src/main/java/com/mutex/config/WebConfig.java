package com.mutex.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.config.ResourceHandlerRegistry;
import org.springframework.web.reactive.config.WebFluxConfigurer;

import java.nio.file.Paths;

@Configuration
public class WebConfig implements WebFluxConfigurer {
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String logosPath = Paths.get("storage", "logos").toAbsolutePath().toUri().toString();
        registry.addResourceHandler("/api/public/logos/**")
                .addResourceLocations(logosPath);
    }
}
