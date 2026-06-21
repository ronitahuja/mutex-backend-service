package com.mutex.ai.service.llm;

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
    public Flux<LlmMessageChunk> streamChat(List<Map<String, Object>> messages, String systemPrompt, String model, Double temperature, List<Map<String, Object>> tools) {
        Map<String, Object> requestBody = new HashMap<>();

        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            Map<String, Object> systemInstruction = new HashMap<>();
            Map<String, Object> parts = new HashMap<>();
            parts.put("text", systemPrompt);
            systemInstruction.put("parts", parts);
            requestBody.put("systemInstruction", systemInstruction);
        }

        List<Map<String, Object>> geminiMessages = new ArrayList<>();
        for (Map<String, Object> msg : messages) {
            Map<String, Object> parts = new HashMap<>();
            // TODO: handle tool responses here? Currently we only handle string text messages in mapping
            if (msg.containsKey("content")) {
                parts.put("text", msg.get("content"));
            }
            Map<String, Object> geminiMsg = new HashMap<>();
            // map role user -> user, assistant -> model
            String role = "user".equals(msg.get("role")) ? "user" : "model";
            geminiMsg.put("role", role);
            geminiMsg.put("parts", List.of(parts));
            geminiMessages.add(geminiMsg);
        }
        requestBody.put("contents", geminiMessages);

        if (temperature != null) {
            Map<String, Object> generationConfig = new HashMap<>();
            generationConfig.put("temperature", temperature);
            requestBody.put("generationConfig", generationConfig);
        }

        if (tools != null && !tools.isEmpty()) {
            requestBody.put("tools", tools);
        }

        String finalModel = model != null ? model : "gemini-1.5-pro-latest";
        String uri = "/models/" + finalModel + ":streamGenerateContent?key=" + apiKey;

        return webClient.post()
                .uri(uri)
                .bodyValue(requestBody)
                .retrieve()
                .bodyToFlux(String.class)
                .filter(line -> line.startsWith("data: "))
                .mapNotNull(line -> {
                    try {
                        String json = line.substring(6);
                        Map<String, Object> response = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Map.class);
                        List<Map<String, Object>> candidates = (List<Map<String, Object>>) response.get("candidates");
                        if (candidates != null && !candidates.isEmpty()) {
                            Map<String, Object> content = (Map<String, Object>) candidates.get(0).get("content");
                            if (content != null) {
                                List<Map<String, Object>> parts = (List<Map<String, Object>>) content.get("parts");
                                if (parts != null && !parts.isEmpty()) {
                                    Map<String, Object> part = parts.get(0);
                                    
                                    LlmMessageChunk chunk = new LlmMessageChunk();
                                    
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
                        return null;
                    } catch (Exception e) {
                        return null;
                    }
                })
                .onErrorResume(e -> {
                    log.error("Error streaming Gemini response: {}", e.getMessage());
                    LlmMessageChunk errChunk = new LlmMessageChunk();
                    errChunk.setContent("Error getting AI response: " + e.getMessage());
                    return Flux.just(errChunk);
                });
    }
}
