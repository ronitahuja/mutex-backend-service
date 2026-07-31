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
public class OpenAiApi implements LlmApi {

    private final String apiKey;
    private final String baseUrl;
    private final WebClient webClient;

    public OpenAiApi(String apiKey, WebClient.Builder webClientBuilder) {
        this(apiKey, "https://api.openai.com/v1", webClientBuilder, Map.of());
    }

    protected OpenAiApi(
            String apiKey,
            String baseUrl,
            WebClient.Builder webClientBuilder,
            Map<String, String> providerHeaders) {
        this.apiKey = apiKey;
        this.baseUrl = baseUrl;
        WebClient.Builder clientBuilder = webClientBuilder.clone()
                .baseUrl(this.baseUrl)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + this.apiKey)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
        providerHeaders.forEach(clientBuilder::defaultHeader);
        this.webClient = clientBuilder.build();
    }

    @Override
    public Flux<LlmMessageChunk> streamChat(
            List<Map<String, Object>> messages,
            String systemPrompt,
            String model,
            Double temperature,
            List<Map<String, Object>> tools,
            Integer maxOutputTokens) {
        return streamChatInternal(
                messages,
                systemPrompt,
                model,
                temperature,
                tools,
                maxOutputTokens,
                false);
    }

    public Flux<LlmMessageChunk> streamChatWithoutReasoning(
            List<Map<String, Object>> messages,
            String systemPrompt,
            String model,
            Double temperature,
            List<Map<String, Object>> tools,
            Integer maxOutputTokens) {
        return streamChatInternal(
                messages,
                systemPrompt,
                model,
                temperature,
                tools,
                maxOutputTokens,
                true);
    }

    @SuppressWarnings("unchecked")
    private Flux<LlmMessageChunk> streamChatInternal(
            List<Map<String, Object>> messages,
            String systemPrompt,
            String model,
            Double temperature,
            List<Map<String, Object>> tools,
            Integer maxOutputTokens,
            boolean suppressReasoning) {
        List<Map<String, Object>> finalMessages = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            finalMessages.add(Map.of("role", "system", "content", systemPrompt));
        }
        finalMessages.addAll(messages);

        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("model", model);
        requestBody.put("messages", finalMessages);
        requestBody.put("stream", true);
        requestBody.put("max_tokens", maxOutputTokens);
        requestBody.put("stream_options", Map.of("include_usage", true));
        if (temperature != null) {
            requestBody.put("temperature", temperature);
        }
        
        if (tools != null && !tools.isEmpty()) {
            requestBody.put("tools", tools);
        }
        if (suppressReasoning) {
            requestBody.put("reasoning", Map.of("enabled", false));
        }
        customizeRequestBody(requestBody);

        // Stateful accumulator for tool calls in this stream
        StringBuilder toolCallId = new StringBuilder();
        StringBuilder toolCallName = new StringBuilder();
        StringBuilder toolCallArgs = new StringBuilder();

        return webClient.post()
                .uri("/chat/completions")
                .bodyValue(requestBody)
                .retrieve()
                .bodyToFlux(String.class)
                .mapNotNull(LlmSsePayload::extract)
                .mapNotNull(json -> {
                    try {
                        Map<String, Object> response = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Map.class);
                        if (response.get("error") != null) {
                            throw new ApiException(
                                    "The AI provider rejected the streamed response.",
                                    org.springframework.http.HttpStatus.BAD_GATEWAY,
                                    "AI_PROVIDER_STREAM_ERROR");
                        }
                        Map<String, Object> usage = (Map<String, Object>) response.get("usage");
                        if (usage != null) {
                            LlmMessageChunk usageChunk = new LlmMessageChunk();
                            usageChunk.setInputTokens(numberValue(usage.get("prompt_tokens")));
                            usageChunk.setOutputTokens(numberValue(usage.get("completion_tokens")));
                            return usageChunk;
                        }
                        List<Map<String, Object>> choices = (List<Map<String, Object>>) response.get("choices");
                        if (choices != null && !choices.isEmpty()) {
                            Map<String, Object> choice = choices.get(0);
                            Map<String, Object> delta = (Map<String, Object>) choice.get("delta");
                            if (delta == null
                                    && choice.get("message") instanceof Map<?, ?> message) {
                                delta = (Map<String, Object>) message;
                            }
                            
                            LlmMessageChunk chunk = new LlmMessageChunk();
                            
                            if (delta != null) {
                                String content = textContent(delta.get("content"));
                                if (content != null) {
                                    chunk.setContent(content);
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
                            if (finishReason != null
                                    && toolCallName.length() > 0) {
                                chunk.setToolCallId(toolCallId.toString());
                                chunk.setToolCallName(toolCallName.toString());
                                chunk.setToolCallArgs(toolCallArgs.toString());
                                return chunk;
                            }
                        }
                        return null;
                    } catch (ApiException error) {
                        throw error;
                    } catch (Exception e) {
                        log.warn(
                                "Ignoring malformed OpenAI-compatible stream event: {}",
                                e.getClass().getSimpleName());
                        return null;
                    }
                })
                .onErrorResume(e -> {
                    log.warn(
                            "OpenAI-compatible streaming request failed: {}",
                            e.getClass().getSimpleName());
                    return e instanceof ApiException
                            ? Flux.error(e)
                            : Flux.error(new ApiException(
                                    "The AI provider request failed.",
                                    org.springframework.http.HttpStatus.BAD_GATEWAY));
                });
    }

    protected void customizeRequestBody(Map<String, Object> requestBody) {
        // Provider-specific adapters may add routing preferences.
    }

    private static String textContent(Object value) {
        if (value instanceof String text) {
            return text.isEmpty() ? null : text;
        }
        if (!(value instanceof List<?> parts)) {
            return null;
        }
        StringBuilder text = new StringBuilder();
        for (Object part : parts) {
            if (part instanceof Map<?, ?> item
                    && "text".equals(item.get("type"))
                    && item.get("text") instanceof String itemText) {
                text.append(itemText);
            }
        }
        return text.isEmpty() ? null : text.toString();
    }

    private Integer numberValue(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }
}
