package com.mutex.ai.service.llm;

import com.mutex.common.exception.ApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
public class GeminiApi implements LlmApi {

    private final String apiKey;
    private final String baseUrl;
    private final WebClient webClient;

    public GeminiApi(String apiKey, WebClient.Builder webClientBuilder) {
        this.apiKey = apiKey;
        this.baseUrl = "https://generativelanguage.googleapis.com/v1beta";
        this.webClient = webClientBuilder
                .baseUrl(this.baseUrl)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    @Override
    @SuppressWarnings("unchecked")
    public Flux<LlmMessageChunk> streamChat(
            List<Map<String, Object>> messages,
            String systemPrompt,
            String model,
            Double temperature,
            List<Map<String, Object>> tools,
            Integer maxOutputTokens) {
        Map<String, Object> requestBody = new HashMap<>();

        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            Map<String, Object> systemInstruction = new HashMap<>();
            Map<String, Object> parts = new HashMap<>();
            parts.put("text", systemPrompt);
            systemInstruction.put("parts", List.of(parts));
            requestBody.put("systemInstruction", systemInstruction);
        }

        List<Map<String, Object>> geminiMessages = new ArrayList<>();
        for (Map<String, Object> msg : messages) {
            List<Map<String, Object>> parts = new ArrayList<>();
            if (msg.containsKey("content")) {
                parts.add(Map.of("text", msg.get("content")));
            }
            if (msg.get("geminiFunctionCall") instanceof Map<?, ?> functionCall) {
                parts.add(Map.of("functionCall", functionCall));
            }
            if (msg.get("geminiFunctionResponse") instanceof Map<?, ?> functionResponse) {
                parts.add(Map.of("functionResponse", functionResponse));
            }
            if (parts.isEmpty()) {
                continue;
            }
            Map<String, Object> geminiMsg = new HashMap<>();
            String role = "user".equals(msg.get("role")) ? "user" : "model";
            geminiMsg.put("role", role);
            geminiMsg.put("parts", parts);
            geminiMessages.add(geminiMsg);
        }
        requestBody.put("contents", geminiMessages);

        Map<String, Object> generationConfig = new HashMap<>();
        generationConfig.put("maxOutputTokens", maxOutputTokens);
        if (temperature != null) {
            generationConfig.put("temperature", temperature);
        }
        requestBody.put("generationConfig", generationConfig);

        if (tools != null && !tools.isEmpty()) {
            requestBody.put("tools", tools);
        }

        String finalModel = model != null ? model : "gemini-1.5-pro-latest";
        String uri = "/models/" + finalModel
                + ":streamGenerateContent?alt=sse&key=" + apiKey;

        return webClient.post()
                .uri(uri)
                .bodyValue(requestBody)
                .retrieve()
                .bodyToFlux(String.class)
                .mapNotNull(LlmSsePayload::extract)
                .mapNotNull(json -> {
                    try {
                        Map<String, Object> response = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Map.class);
                        Map<String, Object> usage =
                                (Map<String, Object>) response.get("usageMetadata");
                        List<Map<String, Object>> candidates = (List<Map<String, Object>>) response.get("candidates");
                        if (candidates != null && !candidates.isEmpty()) {
                            Map<String, Object> content = (Map<String, Object>) candidates.get(0).get("content");
                            if (content != null) {
                                List<Map<String, Object>> parts = (List<Map<String, Object>>) content.get("parts");
                                if (parts != null && !parts.isEmpty()) {
                                    Map<String, Object> part = parts.get(0);
                                    
                                    LlmMessageChunk chunk = new LlmMessageChunk();
                                    applyUsage(chunk, usage);
                                    
                                    if (part.containsKey("text")) {
                                        chunk.setContent((String) part.get("text"));
                                        return chunk;
                                    } else if (part.containsKey("functionCall")) {
                                        Map<String, Object> functionCall = (Map<String, Object>) part.get("functionCall");
                                        chunk.setToolCallName((String) functionCall.get("name"));
                                        Map<String, Object> args = (Map<String, Object>) functionCall.get("args");
                                        chunk.setToolCallArgs(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(args));
                                        return chunk;
                                    }
                                }
                            }
                        }
                        if (usage != null) {
                            LlmMessageChunk usageChunk = new LlmMessageChunk();
                            applyUsage(usageChunk, usage);
                            return usageChunk;
                        }
                        return null;
                    } catch (Exception e) {
                        log.warn(
                                "Ignoring malformed Gemini stream event: {}",
                                e.getClass().getSimpleName());
                        return null;
                    }
                })
                .onErrorResume(e -> {
                    log.warn(
                            "Gemini streaming request failed: {}",
                            e.getClass().getSimpleName());
                    return Flux.error(new ApiException(
                            "The AI provider request failed.",
                            org.springframework.http.HttpStatus.BAD_GATEWAY));
                });
    }

    private void applyUsage(
            LlmMessageChunk chunk,
            Map<String, Object> usage) {
        if (usage == null) {
            return;
        }
        chunk.setInputTokens(numberValue(usage.get("promptTokenCount")));
        chunk.setOutputTokens(numberValue(usage.get("candidatesTokenCount")));
    }

    private Integer numberValue(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }
}
