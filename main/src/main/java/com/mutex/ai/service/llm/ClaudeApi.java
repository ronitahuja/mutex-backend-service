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
    public Flux<LlmMessageChunk> streamChat(
            List<Map<String, Object>> messages,
            String systemPrompt,
            String model,
            Double temperature,
            List<Map<String, Object>> tools,
            Integer maxOutputTokens) {
        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("model", model != null ? model : "claude-3-5-sonnet-20241022");
        requestBody.put("messages", messages);
        requestBody.put("stream", true);
        requestBody.put("max_tokens", maxOutputTokens);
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
                .mapNotNull(LlmSsePayload::extract)
                .mapNotNull(json -> {
                    try {
                        Map<String, Object> response = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Map.class);
                        String type = (String) response.get("type");
                        
                        LlmMessageChunk chunk = new LlmMessageChunk();

                        if ("message_start".equals(type)) {
                            Map<String, Object> message =
                                    (Map<String, Object>) response.get("message");
                            Map<String, Object> usage = message != null
                                    ? (Map<String, Object>) message.get("usage")
                                    : null;
                            if (usage != null) {
                                chunk.setInputTokens(numberValue(usage.get("input_tokens")));
                                chunk.setOutputTokens(numberValue(usage.get("output_tokens")));
                                return chunk;
                            }
                        } else if ("message_delta".equals(type)) {
                            Map<String, Object> usage =
                                    (Map<String, Object>) response.get("usage");
                            if (usage != null) {
                                chunk.setOutputTokens(numberValue(usage.get("output_tokens")));
                                return chunk;
                            }
                        } else if ("content_block_delta".equals(type)) {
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
                        log.warn(
                                "Ignoring malformed Claude stream event: {}",
                                e.getClass().getSimpleName());
                        return null;
                    }
                })
                .onErrorResume(e -> {
                    log.warn(
                            "Claude streaming request failed: {}",
                            e.getClass().getSimpleName());
                    return Flux.error(new ApiException(
                            "The AI provider request failed.",
                            org.springframework.http.HttpStatus.BAD_GATEWAY));
                });
    }

    private Integer numberValue(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }
}
