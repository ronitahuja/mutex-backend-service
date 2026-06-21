package com.mutex.terminal.controller;

import com.mutex.terminal.repository.TerminalSessionRepository;
import com.mutex.terminal.service.DockerTerminalService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.net.URI;

@RestController
@RequestMapping("/api/preview")
@RequiredArgsConstructor
@Slf4j
public class PreviewProxyController {

    private final DockerTerminalService dockerTerminalService;
    private final TerminalSessionRepository terminalSessionRepository;
    private final WebClient webClient = WebClient.builder().build();

    @RequestMapping("/{sessionId}/{port}/**")
    public Mono<Void> proxyRequest(
            @PathVariable String sessionId,
            @PathVariable int port,
            ServerHttpRequest request,
            ServerHttpResponse response) {
        
        return org.springframework.security.core.context.ReactiveSecurityContextHolder.getContext()
                .map(ctx -> ctx.getAuthentication().getName())
                .flatMap(username -> terminalSessionRepository.findFirstBySessionIdAndStatusOrderByCreatedAtDesc(sessionId, "RUNNING")
                        .switchIfEmpty(Mono.error(new RuntimeException("Terminal session not found or not running")))
                        // Ensure only the owner or a recruiter can access this session proxy
                        // For a real production app, you'd check roles or ownership here.
                        .flatMap(session -> dockerTerminalService.getMappedHostPort(session.getContainerId(), port))
                )
                .flatMap(hostPort -> {
                    String path = request.getURI().getPath().replaceFirst("/api/preview/" + sessionId + "/" + port, "");
                    if (path.isEmpty()) path = "/";
                    String query = request.getURI().getQuery() != null ? "?" + request.getURI().getQuery() : "";
                    
                    String targetUrl = "http://localhost:" + hostPort + path + query;
                    
                    return webClient.method(request.getMethod() != null ? request.getMethod() : HttpMethod.GET)
                            .uri(URI.create(targetUrl))
                            .headers(headers -> {
                                headers.putAll(request.getHeaders());
                                headers.remove("Host");
                            })
                            .body(request.getBody(), DataBuffer.class)
                            .exchangeToMono(clientResponse -> {
                                response.setStatusCode(clientResponse.statusCode());
                                response.getHeaders().putAll(clientResponse.headers().asHttpHeaders());
                                // Ensure iframe embedding is allowed
                                response.getHeaders().remove("X-Frame-Options");
                                response.getHeaders().remove("Content-Security-Policy");
                                return response.writeWith(clientResponse.bodyToFlux(DataBuffer.class));
                            });
                })
                .onErrorResume(e -> {
                    log.error("Proxy error: {}", e.getMessage());
                    response.setStatusCode(org.springframework.http.HttpStatus.BAD_GATEWAY);
                    return response.setComplete();
                });
    }
}
