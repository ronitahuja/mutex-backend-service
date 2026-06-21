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
public class OpenAiApi implements LlmApi {

    private final String apiKey;
    private final String baseUrl;
    private final WebClient webClient;

    public OpenAiApi(String apiKey, WebClient.Builder webClientBuilder) {
        this.apiKey = apiKey;
        this.baseUrl = "https://api.openai.com/v1";
        this.webClient = webClientBuilder
                .baseUrl(this.baseUrl)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + this.apiKey)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    @Override
    @SuppressWarnings("unchecked")
    public Flux<LlmMessageChunk> streamChat(List<Map<String, Object>> messages, String systemPrompt, String model, Double temperature, List<Map<String, Object>> tools) {
        List<Map<String, Object>> finalMessages = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            finalMessages.add(Map.of("role", "system", "content", systemPrompt));
        }
        finalMessages.addAll(messages);

        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("model", model);
        requestBody.put("messages", finalMessages);
        requestBody.put("stream", true);
        requestBody.put("max_tokens", 2048);
        if (temperature != null) {
            requestBody.put("temperature", temperature);
        }
        
        if (tools != null && !tools.isEmpty()) {
            requestBody.put("tools", tools);
        }

        // Stateful accumulator for tool calls in this stream
        StringBuilder toolCallId = new StringBuilder();
        StringBuilder toolCallName = new StringBuilder();
        StringBuilder toolCallArgs = new StringBuilder();

        return webClient.post()
                .uri("/chat/completions")
                .bodyValue(requestBody)
                .retrieve()
                .bodyToFlux(String.class)
                .filter(line -> line.startsWith("data: ") && !line.equals("data: [DONE]"))
                .mapNotNull(line -> {
                    try {
                        String json = line.substring(6);
                        Map<String, Object> response = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Map.class);
                        List<Map<String, Object>> choices = (List<Map<String, Object>>) response.get("choices");
                        if (choices != null && !choices.isEmpty()) {
                            Map<String, Object> choice = choices.get(0);
                            Map<String, Object> delta = (Map<String, Object>) choice.get("delta");
                            
                            LlmMessageChunk chunk = new LlmMessageChunk();
                            
                            if (delta != null) {
                                if (delta.containsKey("content") && delta.get("content") != null) {
                                    chunk.setContent((String) delta.get("content"));
                                    return chunk;
                                }
                                
                                if (delta.containsKey("tool_calls")) {
                                    List<Map<String, Object>> toolCalls = (List<Map<String, Object>>) delta.get("tool_calls");
                                    if (toolCalls != null && !toolCalls.isEmpty()) {
                                        Map<String, Object> tc = toolCalls.get(0);
                                        if (tc.containsKey("id") && tc.get("id") != null) {
                                            toolCallId.append(tc.get("id"));
                                        }
                                        if (tc.containsKey("function")) {
                                            Map<String, Object> func = (Map<String, Object>) tc.get("function");
                                            if (func.containsKey("name") && func.get("name") != null) {
                                                toolCallName.append(func.get("name"));
                                            }
                                            if (func.containsKey("arguments") && func.get("arguments") != null) {
                                                toolCallArgs.append(func.get("arguments"));
                                            }
                                        }
                                    }
                                }
                            }
                            
                            String finishReason = (String) choice.get("finish_reason");
                            if ("tool_calls".equals(finishReason)) {
                                chunk.setToolCallId(toolCallId.toString());
                                chunk.setToolCallName(toolCallName.toString());
                                chunk.setToolCallArgs(toolCallArgs.toString());
                                return chunk;
                            }
                        }
                        return null;
                    } catch (Exception e) {
                        return null;
                    }
                })
                .onErrorResume(e -> {
                    log.error("Error streaming OpenAI response: {}", e.getMessage());
                    LlmMessageChunk errChunk = new LlmMessageChunk();
                    errChunk.setContent("Error getting AI response: " + e.getMessage());
                    return Flux.just(errChunk);
                });
    }
}
