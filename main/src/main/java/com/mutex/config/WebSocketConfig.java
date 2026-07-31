package com.mutex.config;

import com.mutex.terminal.handler.ScreenStreamWebSocketHandler;
import com.mutex.terminal.handler.TerminalWebSocketHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.HandlerMapping;
import org.springframework.web.reactive.handler.SimpleUrlHandlerMapping;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.server.support.WebSocketHandlerAdapter;

import java.util.HashMap;
import java.util.Map;

@Configuration
@RequiredArgsConstructor
public class WebSocketConfig {
    private final TerminalWebSocketHandler terminalWebSocketHandler;
    private final ScreenStreamWebSocketHandler screenStreamWebSocketHandler;
    private final CorsConfig corsConfig;

    @Bean
    public HandlerMapping webSocketHandlerMapping() {
        Map<String, WebSocketHandler> map = new HashMap<>();
        map.put("/ws/terminal/{projectId}", terminalWebSocketHandler);
        map.put(
                "/ws/screen/{projectId}/{candidateEmail}",
                screenStreamWebSocketHandler);

        SimpleUrlHandlerMapping mapping = new SimpleUrlHandlerMapping(map, -1);

        org.springframework.web.cors.CorsConfiguration corsConfig = new org.springframework.web.cors.CorsConfiguration();
        corsConfig.setAllowedOriginPatterns(
                this.corsConfig.allowedOriginPatterns());
        corsConfig.addAllowedHeader("*");
        corsConfig.addAllowedMethod("*");
        mapping.setCorsConfigurations(java.util.Collections.singletonMap("*", corsConfig));

        return mapping;
    }

    @Bean
    public WebSocketHandlerAdapter webSocketHandlerAdapter() {
        return new WebSocketHandlerAdapter();
    }
}
