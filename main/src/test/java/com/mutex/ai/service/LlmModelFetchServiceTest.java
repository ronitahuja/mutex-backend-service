package com.mutex.ai.service;

import com.mutex.common.exception.ApiException;
import com.mutex.recruiter.dto.LlmModelDto;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LlmModelFetchServiceTest {

    private final LlmModelFetchService service =
            new LlmModelFetchService(WebClient.builder());

    @Test
    void parsesOpenRouterModelsAndPrefersCompletionLimit() {
        Map<String, Object> response = Map.of(
                "data",
                List.of(
                        Map.of(
                                "id", "vendor/model-b",
                                "context_length", 200_000L,
                                "top_provider", Map.of("max_completion_tokens", 8192)),
                        Map.of(
                                "id", "vendor/model-a",
                                "context_length", 64_000)));

        List<LlmModelDto> models = service.parseOpenRouterModels(response);

        assertEquals(List.of("vendor/model-a", "vendor/model-b"),
                models.stream().map(LlmModelDto::getId).toList());
        assertEquals(64_000, models.get(0).getInputTokenLimit());
        assertEquals(16_384, models.get(0).getOutputTokenLimit());
        assertEquals(200_000, models.get(1).getInputTokenLimit());
        assertEquals(8192, models.get(1).getOutputTokenLimit());
    }

    @Test
    void ignoresMalformedOpenRouterEntries() {
        Map<String, Object> response = Map.of(
                "data",
                List.of(Map.of("name", "missing-id"), "not-a-model"));

        assertTrue(service.parseOpenRouterModels(response).isEmpty());
        assertTrue(service.parseOpenRouterModels(Map.of()).isEmpty());
    }

    @Test
    void mapsRejectedOpenRouterKeyToFormErrorInsteadOfMutexAuthenticationError() {
        ApiException error = service.openRouterStatusException(401);

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertTrue(error.getMessage().contains("API key"));
    }

    @Test
    void mapsOpenRouterRateLimitAndServiceFailure() {
        assertEquals(
                HttpStatus.TOO_MANY_REQUESTS,
                service.openRouterStatusException(429).getStatus());
        assertEquals(
                HttpStatus.BAD_GATEWAY,
                service.openRouterStatusException(500).getStatus());
    }

    @Test
    void consumesRejectedOpenRouterResponseAndPreservesMutexSessionSemantics() {
        WebClient.Builder rejectedResponseClient = WebClient.builder()
                .exchangeFunction(request -> Mono.just(
                        ClientResponse.create(HttpStatus.UNAUTHORIZED).build()));
        LlmModelFetchService rejectedResponseService =
                new LlmModelFetchService(rejectedResponseClient);

        ApiException error = assertThrows(
                ApiException.class,
                () -> rejectedResponseService
                        .fetchModels("openrouter", "test-key", null)
                        .block());

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
    }

    @Test
    void retriesOneTransientOpenRouterTransportFailure() {
        AtomicInteger attempts = new AtomicInteger();
        WebClient.Builder transientResponseClient = WebClient.builder()
                .exchangeFunction(request -> {
                    if (attempts.incrementAndGet() == 1) {
                        return Mono.error(new WebClientRequestException(
                                new IOException("temporary network interruption"),
                                HttpMethod.GET,
                                URI.create("https://openrouter.ai/api/v1/models"),
                                HttpHeaders.EMPTY));
                    }
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .header(
                                    HttpHeaders.CONTENT_TYPE,
                                    MediaType.APPLICATION_JSON_VALUE)
                            .body("""
                                    {"data":[{"id":"vendor/model","context_length":4096}]}
                                    """)
                            .build());
                });
        LlmModelFetchService transientResponseService =
                new LlmModelFetchService(transientResponseClient);

        List<LlmModelDto> models = transientResponseService
                .fetchModels("openrouter", "test-key", null)
                .block();

        assertEquals(2, attempts.get());
        assertEquals(List.of("vendor/model"),
                models.stream().map(LlmModelDto::getId).toList());
    }

    @Test
    void rejectsModelCatalogEndpointsThatCouldProxyInternalRequests() {
        assertEquals(
                "https://api.openai.com/v1/models",
                LlmModelFetchService
                        .requireSafeOpenAiModelsEndpoint(null));
        assertEquals(
                "https://api.openai.com/v1/models",
                LlmModelFetchService
                        .requireSafeOpenAiModelsEndpoint(
                                "https://api.openai.com/v1/models"));

        ApiException privateHost = assertThrows(
                ApiException.class,
                () -> LlmModelFetchService
                        .requireSafeOpenAiModelsEndpoint(
                                "http://127.0.0.1:8080/actuator"));
        ApiException lookalikeHost = assertThrows(
                ApiException.class,
                () -> LlmModelFetchService
                        .requireSafeOpenAiModelsEndpoint(
                                "https://api.openai.com.example/v1/models"));

        assertEquals(HttpStatus.BAD_REQUEST, privateHost.getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, lookalikeHost.getStatus());
    }
}
