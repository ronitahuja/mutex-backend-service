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
public class ClaudeApi implements LlmApi {

    private final String apiKey;
    private final String baseUrl;
    private final WebClient webClient;

    public ClaudeApi(String apiKey, WebClient.Builder webClientBuilder) {
        this.apiKey = apiKey;
        this.baseUrl = "https://api.anthropic.com/v1";
        this.webClient = webClientBuilder
                .baseUrl(this.baseUrl)
                .defaultHeader("x-api-key", this.apiKey)
                .defaultHeader("anthropic-version", "2023-06-01")
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    @Override
    @SuppressWarnings("unchecked")
    public Flux<LlmMessageChunk> streamChat(List<Map<String, Object>> messages, String systemPrompt, String model, Double temperature, List<Map<String, Object>> tools) {
        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("model", model != null ? model : "claude-3-5-sonnet-20241022");
        requestBody.put("messages", messages);
        requestBody.put("stream", true);
        requestBody.put("max_tokens", 2048);
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            requestBody.put("system", systemPrompt);
        }
        if (temperature != null) {
            requestBody.put("temperature", temperature);
        }
        if (tools != null && !tools.isEmpty()) {
            requestBody.put("tools", tools);
        }

        StringBuilder toolCallId = new StringBuilder();
        StringBuilder toolCallName = new StringBuilder();
        StringBuilder toolCallArgs = new StringBuilder();

        return webClient.post()
                .uri("/messages")
                .bodyValue(requestBody)
                .retrieve()
                .bodyToFlux(String.class)
                .filter(line -> line.startsWith("data: "))
                .mapNotNull(line -> {
                    try {
                        String json = line.substring(6);
                        Map<String, Object> response = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Map.class);
                        String type = (String) response.get("type");
                        
                        LlmMessageChunk chunk = new LlmMessageChunk();

                        if ("content_block_delta".equals(type)) {
                            Map<String, Object> delta = (Map<String, Object>) response.get("delta");
                            if (delta != null) {
                                if ("text_delta".equals(delta.get("type"))) {
                                    chunk.setContent((String) delta.get("text"));
                                    return chunk;
                                } else if ("input_json_delta".equals(delta.get("type"))) {
                                    toolCallArgs.append((String) delta.get("partial_json"));
                                }
                            }
                        } else if ("content_block_start".equals(type)) {
                            Map<String, Object> contentBlock = (Map<String, Object>) response.get("content_block");
                            if (contentBlock != null && "tool_use".equals(contentBlock.get("type"))) {
                                toolCallId.append((String) contentBlock.get("id"));
                                toolCallName.append((String) contentBlock.get("name"));
                            }
                        } else if ("content_block_stop".equals(type)) {
                            // If we just finished a tool block, emit it
                            if (toolCallName.length() > 0) {
                                chunk.setToolCallId(toolCallId.toString());
                                chunk.setToolCallName(toolCallName.toString());
                                chunk.setToolCallArgs(toolCallArgs.toString());
                                
                                // Reset builders for next possible tool in same message
                                toolCallId.setLength(0);
                                toolCallName.setLength(0);
                                toolCallArgs.setLength(0);
                                return chunk;
                            }
                        }
                        
                        return null;
                    } catch (Exception e) {
                        return null;
                    }
                })
                .onErrorResume(e -> {
                    log.error("Error streaming Claude response: {}", e.getMessage());
                    LlmMessageChunk errChunk = new LlmMessageChunk();
                    errChunk.setContent("Error getting AI response: " + e.getMessage());
                    return Flux.just(errChunk);
                });
    }
}
