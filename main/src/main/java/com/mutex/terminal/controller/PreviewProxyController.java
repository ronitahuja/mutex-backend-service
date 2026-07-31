package com.mutex.terminal.controller;

import com.mutex.auth.security.CandidateRequestScope;
import com.mutex.terminal.repository.TerminalSessionRepository;
import com.mutex.terminal.service.DockerTerminalService;
import com.mutex.project.service.ProjectSessionService;
import com.mutex.common.exception.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.util.Set;

@RestController
@RequestMapping("/api/preview")
@RequiredArgsConstructor
@Slf4j
@PreAuthorize("hasRole('CANDIDATE')")
public class PreviewProxyController {
    private static final Set<Integer> ALLOWED_PREVIEW_PORTS =
            Set.of(3000, 4200, 5173, 8080);

    private final DockerTerminalService dockerTerminalService;
    private final TerminalSessionRepository terminalSessionRepository;
    private final ProjectSessionService projectSessionService;
    private final WebClient webClient = WebClient.builder().build();

    @RequestMapping("/{sessionId}/{port}/**")
    public Mono<Void> proxyRequest(
            @PathVariable String sessionId,
            @PathVariable int port,
            ServerHttpRequest request,
            ServerHttpResponse response,
            Authentication authentication) {
        if (!isAllowedPreviewPort(port)) {
            return Mono.error(ApiException.badRequest(
                    "This preview port is not supported"));
        }

        CandidateRequestScope scope =
                CandidateRequestScope.require(authentication);
        return projectSessionService.getAuthorizedCandidateSession(
                        sessionId,
                        scope.email(),
                        scope.projectId(),
                        scope.projectAccessId(),
                        scope.tenantId())
                .then(terminalSessionRepository
                            .findFirstByTenantIdAndProjectSessionIdAndStatusOrderByCreatedAtDesc(
                                    scope.tenantId(),
                                    sessionId,
                                    "RUNNING")
                        .switchIfEmpty(Mono.error(new RuntimeException("Terminal session not found or not running")))
                        .flatMap(session -> dockerTerminalService.getMappedHostPort(
                                session.getContainerId(),
                                port)))
                .flatMap(hostPort -> {
                    String path = request.getURI().getPath().replaceFirst("/api/preview/" + sessionId + "/" + port, "");
                    if (path.isEmpty()) path = "/";
                    String query = request.getURI().getQuery() != null ? "?" + request.getURI().getQuery() : "";
                    
                    String targetUrl = "http://localhost:" + hostPort + path + query;
                    
                    return webClient.method(request.getMethod() != null ? request.getMethod() : HttpMethod.GET)
                            .uri(URI.create(targetUrl))
                            .headers(headers -> {
                                headers.clear();
                                headers.putAll(forwardRequestHeaders(
                                        request.getHeaders()));
                            })
                            .body(request.getBody(), DataBuffer.class)
                            .exchangeToMono(clientResponse -> {
                                response.setStatusCode(clientResponse.statusCode());
                                response.getHeaders().putAll(clientResponse.headers().asHttpHeaders());
                                // Ensure iframe embedding is allowed
                                response.getHeaders().remove("X-Frame-Options");
                                response.getHeaders().remove("Content-Security-Policy");
                                response.getHeaders().remove(HttpHeaders.SET_COOKIE);
                                response.getHeaders().remove(HttpHeaders.CONNECTION);
                                response.getHeaders().remove(
                                        HttpHeaders.TRANSFER_ENCODING);
                                return response.writeWith(clientResponse.bodyToFlux(DataBuffer.class));
                            });
                })
                .onErrorResume(ApiException.class, error -> {
                    response.setStatusCode(error.getStatus());
                    return response.setComplete();
                })
                .onErrorResume(e -> {
                    log.error("Proxy error: {}", e.getMessage());
                    response.setStatusCode(org.springframework.http.HttpStatus.BAD_GATEWAY);
                    return response.setComplete();
                });
    }

    static boolean isAllowedPreviewPort(int port) {
        return ALLOWED_PREVIEW_PORTS.contains(port);
    }

    static HttpHeaders forwardRequestHeaders(HttpHeaders source) {
        HttpHeaders forwarded = new HttpHeaders();
        forwarded.putAll(source);
        forwarded.remove(HttpHeaders.AUTHORIZATION);
        forwarded.remove(HttpHeaders.COOKIE);
        forwarded.remove(HttpHeaders.HOST);
        forwarded.remove(HttpHeaders.CONNECTION);
        forwarded.remove(HttpHeaders.UPGRADE);
        forwarded.remove(HttpHeaders.TE);
        forwarded.remove(HttpHeaders.TRANSFER_ENCODING);
        forwarded.remove("Proxy-Authorization");
        forwarded.remove("Proxy-Authenticate");
        forwarded.remove("Keep-Alive");
        return forwarded;
    }
}
