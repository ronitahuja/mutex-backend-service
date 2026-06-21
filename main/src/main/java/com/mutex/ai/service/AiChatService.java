package com.mutex.ai.service;

import com.mutex.ai.dto.ChatRequest;
import com.mutex.ai.model.ChatMessage;
import com.mutex.ai.model.ChatSession;
import com.mutex.ai.model.CodeChunk;
import com.mutex.ai.repository.ChatSessionRepository;
import com.mutex.common.exception.ApiException;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.model.LlmOption;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.ai.service.llm.LlmApi;
import com.mutex.ai.service.llm.LlmApiFactory;
import com.mutex.ai.service.llm.LlmMessageChunk;
import com.mutex.ai.service.mcp.McpClient;
import com.mutex.ai.service.mcp.McpToolMapper;
import com.mutex.config.LocalStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
    private final LlmApiFactory llmApiFactory;
    private final WebClient.Builder webClientBuilder;
    private final LocalStorageService localStorageService;

    public Flux<String> sendMessage(String projectId, String userId, ChatRequest request) {
        return projectSessionRepository.findById(projectId)
                .switchIfEmpty(Mono.error(new ApiException("Project not found", org.springframework.http.HttpStatus.NOT_FOUND)))
                .flatMapMany(project -> {
                    Mono<String> contextMono = Mono.just(buildSmallProjectContext(project, request.currentFilePath()));

                    return contextMono.flatMapMany(context ->
                            getOrCreateSession(projectId, userId)
                                    .flatMapMany(session -> {
                                        String defaultSysPrompt = buildSystemPrompt(project, context);
                                        
                                        LlmOption selectedOption = null;
                                        if (project.getLlmOptions() != null && request.llmOptionId() != null) {
                                            selectedOption = project.getLlmOptions().stream()
                                                    .filter(opt -> request.llmOptionId().equals(opt.getId()))
                                                    .findFirst().orElse(null);
                                        }

                                        LlmOption finalSelectedOption = selectedOption;
                                        String skillS3Key = finalSelectedOption != null ? finalSelectedOption.getSkillS3Key() : null;

                                        return fetchAndParseSkillZip(skillS3Key).flatMapMany(skillRules -> {
                                            if (finalSelectedOption == null || finalSelectedOption.getProvider() == null || finalSelectedOption.getApiKey() == null || finalSelectedOption.getApiKey().isEmpty()) {
                                                return Flux.error(new ApiException("AI Model is not configured for this project.", org.springframework.http.HttpStatus.BAD_REQUEST));
                                            }

                                            String finalSysPrompt = defaultSysPrompt;
                                            if (finalSelectedOption.getSystemPrompt() != null && !finalSelectedOption.getSystemPrompt().isEmpty()) {
                                                finalSysPrompt = finalSelectedOption.getSystemPrompt() + "\n\nContext:\n" + context;
                                            }

                                            String model = finalSelectedOption.getModel();
                                            if (model == null || model.isEmpty()) {
                                                return Flux.error(new ApiException("AI Model name is missing from configuration.", org.springframework.http.HttpStatus.BAD_REQUEST));
                                            }

                                            Double temperature = finalSelectedOption.getTemperature();

                                            if (skillRules != null && !skillRules.isEmpty()) {
                                                finalSysPrompt += "\n\nAdditional Rules and Skills:\n" + skillRules;
                                            }

                                            String finalModel = model;
                                            Double finalTemp = temperature;
                                            String sysPromptToUse = finalSysPrompt;

                                            List<Map<String, Object>> messages = buildMessages(session, sysPromptToUse, request.message());
                                            
                                            // The client might override the model if allowed, but here we strictly use the configured one
                                            String actualModel = finalModel;

                                            LlmApi llmApi = llmApiFactory.createClient(finalSelectedOption, webClientBuilder);

                                            return initializeMcpClient(finalSelectedOption)
                                                .flatMapMany(mcpContainer -> {
                                                    McpClient mcpClient = mcpContainer.mcpClient;
                                                    List<Map<String, Object>> rawTools = mcpContainer.tools;
                                                    return runAgenticLoop(llmApi, mcpClient, messages, sysPromptToUse, actualModel, finalTemp, rawTools, session, request.message(), 0)
                                                        .doFinally(signalType -> {
                                                            if (mcpClient != null) {
                                                                mcpClient.close();
                                                            }
                                                        });
                                                });
                                        });
                                    })
                    );
                });
    }

    private static class McpContainer {
        public final McpClient mcpClient;
        public final List<Map<String, Object>> tools;
        public McpContainer(McpClient mcpClient, List<Map<String, Object>> tools) {
            this.mcpClient = mcpClient;
            this.tools = tools;
        }
    }

    private static final List<String> ALLOWED_MCP_COMMANDS = List.of("node", "npx", "python", "python3");

    private Mono<McpContainer> initializeMcpClient(LlmOption option) {
        if (option == null || option.getMcpConfig() == null || option.getMcpConfig().isEmpty()) {
            return Mono.just(new McpContainer(null, new ArrayList<>()));
        }
        
        try {
            Map<String, Object> config = new com.fasterxml.jackson.databind.ObjectMapper().readValue(option.getMcpConfig(), Map.class);
            if ("stdio".equals(config.get("transport"))) {
                String command = (String) config.get("command");
                if (command == null || !ALLOWED_MCP_COMMANDS.contains(command.toLowerCase())) {
                    throw new SecurityException("Unapproved MCP command: " + command);
                }
                List<String> args = (List<String>) config.get("args");
                Map<String, String> env = (Map<String, String>) config.get("env");
                
                McpClient client = new McpClient(new com.fasterxml.jackson.databind.ObjectMapper(), command, args, env);
                return client.initialize()
                        .then(client.listTools())
                        .map(tools -> new McpContainer(client, tools))
                        .onErrorResume(e -> {
                            log.error("Failed to initialize MCP client", e);
                            client.close();
                            return Mono.just(new McpContainer(null, new ArrayList<>()));
                        });
            }
            return Mono.just(new McpContainer(null, new ArrayList<>()));
        } catch (Exception e) {
            log.error("Failed to parse MCP config", e);
            return Mono.just(new McpContainer(null, new ArrayList<>()));
        }
    }

    private Flux<String> runAgenticLoop(LlmApi llmApi, McpClient mcpClient,
                                        List<Map<String, Object>> messages, String systemPrompt,
                                        String model, Double temperature, List<Map<String, Object>> mcpToolsRaw,
                                        ChatSession session, String originalUserMessage, int depth) {
        
        if (depth > 5) {
            return saveMessage(session, originalUserMessage, "user")
                    .then(saveAssistantMessage(session, "\n\n*Max tool execution limit reached.*"))
                    .thenMany(Flux.just("\n\n*Max tool execution limit reached.*"));
        }

        List<Map<String, Object>> tools = new ArrayList<>();
        if (mcpToolsRaw != null && !mcpToolsRaw.isEmpty()) {
            if (llmApi instanceof com.mutex.ai.service.llm.OpenAiApi) {
                tools = McpToolMapper.toOpenAiTools(mcpToolsRaw);
            } else if (llmApi instanceof com.mutex.ai.service.llm.ClaudeApi) {
                tools = McpToolMapper.toClaudeTools(mcpToolsRaw);
            } else if (llmApi instanceof com.mutex.ai.service.llm.GeminiApi) {
                tools = McpToolMapper.toGeminiTools(mcpToolsRaw);
            }
        }

        return llmApi.streamChat(messages, systemPrompt, model, temperature, tools)
                .collectList()
                .flatMapMany(chunks -> {
                    StringBuilder fullResponse = new StringBuilder();
                    LlmMessageChunk toolCall = null;
                    
                    for (LlmMessageChunk chunk : chunks) {
                        if (chunk.getContent() != null) {
                            fullResponse.append(chunk.getContent());
                        }
                        if (chunk.isToolCall()) {
                            toolCall = chunk;
                        }
                    }
                    
                    if (toolCall != null) {
                        Map<String, Object> toolCallMsg = new HashMap<>();
                        toolCallMsg.put("id", toolCall.getToolCallId());
                        toolCallMsg.put("type", "function");
                        toolCallMsg.put("function", Map.of("name", toolCall.getToolCallName(), "arguments", toolCall.getToolCallArgs()));
                        
                        Map<String, Object> assistantMsg = new HashMap<>();
                        assistantMsg.put("role", "assistant");
                        if (fullResponse.length() > 0) {
                            assistantMsg.put("content", fullResponse.toString());
                        }
                        assistantMsg.put("tool_calls", List.of(toolCallMsg));
                        
                        messages.add(assistantMsg);
                        
                        Map<String, Object> args = new HashMap<>();
                        try {
                            if (toolCall.getToolCallArgs() != null && !toolCall.getToolCallArgs().isEmpty()) {
                                args = new com.fasterxml.jackson.databind.ObjectMapper().readValue(toolCall.getToolCallArgs(), Map.class);
                            }
                        } catch (Exception e) {
                            log.error("Failed to parse tool arguments", e);
                        }
                        
                        final LlmMessageChunk finalToolCall = toolCall;
                        
                        return mcpClient.callTool(finalToolCall.getToolCallName(), args)
                                .flatMapMany(toolResult -> {
                                    try {
                                        messages.add(Map.of("role", "tool", "tool_call_id", finalToolCall.getToolCallId(), "name", finalToolCall.getToolCallName(), "content", new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(toolResult)));
                                    } catch (Exception e) {
                                        messages.add(Map.of("role", "tool", "tool_call_id", finalToolCall.getToolCallId(), "name", finalToolCall.getToolCallName(), "content", "{}"));
                                    }
                                    return runAgenticLoop(llmApi, mcpClient, messages, systemPrompt, model, temperature, mcpToolsRaw, session, originalUserMessage, depth + 1);
                                })
                                .onErrorResume(e -> {
                                    messages.add(Map.of("role", "tool", "tool_call_id", finalToolCall.getToolCallId(), "name", finalToolCall.getToolCallName(), "content", "{\"error\": \"" + e.getMessage() + "\"}"));
                                    return runAgenticLoop(llmApi, mcpClient, messages, systemPrompt, model, temperature, mcpToolsRaw, session, originalUserMessage, depth + 1);
                                });
                    } else {
                        return saveMessage(session, originalUserMessage, "user")
                                .then(saveAssistantMessage(session, fullResponse.toString()))
                                .thenMany(Flux.fromIterable(chunks).mapNotNull(LlmMessageChunk::getContent));
                    }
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
                        .append(" (chunk ").append(chunk.getChunkIndex()).append(") ---\n`\n");
                sb.append(chunk.getContent()).append("\n`\n");
            });
        }
        return sb.toString();
    }

    private List<Map<String, Object>> buildMessages(ChatSession session, String systemPrompt, String userMessage) {
        List<Map<String, Object>> messages = new ArrayList<>();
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

    private Mono<String> fetchAndParseSkillZip(String skillS3Key) {
        if (skillS3Key == null || skillS3Key.isEmpty()) {
            return Mono.just("");
        }
        return Mono.fromCallable(() -> {
            StringBuilder rules = new StringBuilder();
            try (java.io.InputStream s3Stream = localStorageService.getFileStream(skillS3Key);
                 java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(s3Stream)) {
                
                java.util.zip.ZipEntry zipEntry;
                while ((zipEntry = zis.getNextEntry()) != null) {
                    if (!zipEntry.isDirectory() && (zipEntry.getName().endsWith(".md") || zipEntry.getName().endsWith(".mdc") || zipEntry.getName().endsWith(".txt"))) {
                        byte[] bytes = zis.readAllBytes();
                        rules.append("\n--- ").append(zipEntry.getName()).append(" ---\n");
                        rules.append(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                    }
                }
            } catch (Exception e) {
                log.error("Failed to extract and parse skill zip", e);
            }
            return rules.toString();
        }).subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic());
    }

}
