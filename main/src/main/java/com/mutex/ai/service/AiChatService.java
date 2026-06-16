package com.mutex.ai.service;

import com.mutex.ai.dto.ChatRequest;
import com.mutex.ai.model.ChatMessage;
import com.mutex.ai.model.ChatSession;
import com.mutex.ai.model.CodeChunk;
import com.mutex.ai.repository.ChatSessionRepository;
import com.mutex.common.exception.ApiException;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectSessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class AiChatService {
    private static final int MAX_HISTORY = 10;
    private static final int MAX_SMALL_PROJECT_BYTES = 50 * 1024;
    private final ChatSessionRepository chatSessionRepository;
    private final ProjectSessionRepository projectSessionRepository;
    private final CodeIndexingService codeIndexingService;
    @Value("${ai.openai.api-key:}")
    private String openAiApiKey;
    @Value("${ai.openai.base-url:https://api.openai.com/v1}")
    private String openAiBaseUrl;
    @Value("${ai.openai.default-model:gpt-4o}")
    private String defaultModel;

    public Flux<String> sendMessage(String projectId, String userId, ChatRequest request) {
        return projectSessionRepository.findById(projectId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")))
                .flatMapMany(project -> {
                    long totalBytes = 0; // TODO: Fetch from S3/Docker

                    Mono<String> contextMono;
                    if (totalBytes <= MAX_SMALL_PROJECT_BYTES) {
                        contextMono = Mono.just(buildSmallProjectContext(project, request.currentFilePath()));
                    } else {
                        contextMono = codeIndexingService.findRelevantChunks(projectId, request.message())
                                .map(chunks -> buildLargeProjectContext(project, request.currentFilePath(), chunks));
                    }

                    return contextMono.flatMapMany(context ->
                            getOrCreateSession(projectId, userId)
                                    .flatMapMany(session -> {
                                        String systemPrompt = buildSystemPrompt(project, context);
                                        List<Map<String, String>> messages = buildMessages(session, systemPrompt, request.message());
                                        String model = request.model() != null ? request.model() : defaultModel;

                                        return streamCompletion(messages, model)
                                                .doOnComplete(() -> saveMessage(session, request.message(), "user").subscribe())
                                                .collectList()
                                                .flatMapMany(chunks -> {
                                                    String fullResponse = String.join("", chunks);
                                                    return saveAssistantMessage(session, fullResponse)
                                                            .thenMany(Flux.fromIterable(chunks));
                                                });
                                    })
                    );
                });
    }

    public Mono<ChatSession> getHistory(String projectId, String userId) {
        return getOrCreateSession(projectId, userId);
    }

    public Mono<Void> clearHistory(String projectId, String userId) {
        return chatSessionRepository.findByProjectIdAndUserId(projectId, userId)
                .flatMap(session -> {
                    session.setMessages(new ArrayList<>());
                    session.setUpdatedAt(LocalDateTime.now());
                    return chatSessionRepository.save(session);
                })
                .then();
    }

    private Mono<ChatSession> getOrCreateSession(String projectId, String userId) {
        return chatSessionRepository.findByProjectIdAndUserId(projectId, userId)
                .switchIfEmpty(
                        chatSessionRepository.save(ChatSession.builder()
                                .projectId(projectId)
                                .userId(userId)
                                .messages(new ArrayList<>())
                                .createdAt(LocalDateTime.now())
                                .updatedAt(LocalDateTime.now())
                                .build())
                );
    }

    private Mono<ChatSession> saveMessage(ChatSession session, String content, String role) {
        ChatMessage msg = ChatMessage.builder()
                .role(role)
                .content(content)
                .timestamp(LocalDateTime.now())
                .build();
        List<ChatMessage> messages = new ArrayList<>(session.getMessages());
        messages.add(msg);
        if (messages.size() > MAX_HISTORY * 2) {
            messages = messages.subList(messages.size() - MAX_HISTORY * 2, messages.size());
        }
        session.setMessages(messages);
        session.setUpdatedAt(LocalDateTime.now());
        return chatSessionRepository.save(session);
    }

    private Mono<ChatSession> saveAssistantMessage(ChatSession session, String content) {
        return saveMessage(session, content, "assistant");
    }

    private String buildSystemPrompt(ProjectSession project, String context) {
        return "You are an AI coding assistant for the Mutex platform. " +
                "You are helping a developer work on the project: \"" + project.getName() + "\".\n\n" +
                "The project uses Dockerfile: " + project.getDockerFilePath() + "\n\n" +
                context + "\n\n" +
                "Guidelines:\n" +
                "- Provide concise, accurate code suggestions\n" +
                "- Reference specific files and line numbers when possible\n" +
                "- Explain your reasoning clearly\n" +
                "- If you see bugs, proactively mention them\n" +
                "- Format code blocks with appropriate language tags";
    }

    private String buildSmallProjectContext(ProjectSession project, String currentFilePath) {
        if (currentFilePath != null) {
        }
        String sb = codeIndexingService.buildFileTree(project) + "\n" +
                // TODO: Fetch file content from S3/Docker
                "\nAll project files:\n" +
                codeIndexingService.buildAllFilesContext(project);
        return sb;
    }

    private String buildLargeProjectContext(ProjectSession project, String currentFilePath, List<CodeChunk> relevantChunks) {
        StringBuilder sb = new StringBuilder();
        sb.append(codeIndexingService.buildFileTree(project)).append("\n");
        if (currentFilePath != null) {
            // TODO: Fetch file content from S3/Docker
        }
        if (!relevantChunks.isEmpty()) {
            sb.append("\nRelevant code context:\n");
            relevantChunks.forEach(chunk -> {
                sb.append("\n--- ").append(chunk.getFilePath())
                        .append(" (chunk ").append(chunk.getChunkIndex()).append(") ---\n```\n");
                sb.append(chunk.getContent()).append("\n```\n");
            });
        }
        return sb.toString();
    }

    private List<Map<String, String>> buildMessages(ChatSession session, String systemPrompt, String userMessage) {
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", systemPrompt));

        List<ChatMessage> history = session.getMessages();
        int start = Math.max(0, history.size() - MAX_HISTORY);
        for (int i = start; i < history.size(); i++) {
            ChatMessage msg = history.get(i);
            messages.add(Map.of("role", msg.getRole(), "content", msg.getContent()));
        }
        messages.add(Map.of("role", "user", "content", userMessage));
        return messages;
    }

    @SuppressWarnings("unchecked")
    private Flux<String> streamCompletion(List<Map<String, String>> messages, String model) {
        if (openAiApiKey == null || openAiApiKey.isEmpty()) {
            return Flux.just("AI service not configured. Please set up your OpenAI API key.");
        }

        WebClient client = WebClient.builder()
                .baseUrl(openAiBaseUrl)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + openAiApiKey)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();

        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("model", model);
        requestBody.put("messages", messages);
        requestBody.put("stream", true);
        requestBody.put("max_tokens", 2048);

        return client.post()
                .uri("/chat/completions")
                .bodyValue(requestBody)
                .retrieve()
                .bodyToFlux(String.class)
                .filter(line -> line.startsWith("data: ") && !line.equals("data: [DONE]"))
                .map(line -> {
                    try {
                        String json = line.substring(6);
                        Map<String, Object> response = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Map.class);
                        List<Map<String, Object>> choices = (List<Map<String, Object>>) response.get("choices");
                        if (choices != null && !choices.isEmpty()) {
                            Map<String, Object> delta = (Map<String, Object>) choices.get(0).get("delta");
                            if (delta != null && delta.containsKey("content")) {
                                return (String) delta.get("content");
                            }
                        }
                        return "";
                    } catch (Exception e) {
                        return "";
                    }
                })
                .filter(s -> !s.isEmpty())
                .onErrorResume(e -> {
                    log.error("Error streaming AI response: {}", e.getMessage());
                    return Flux.just("Error getting AI response: " + e.getMessage());
                });
    }
}
