package com.mutex.ai.service;

import com.mutex.ai.dto.ChatRequest;
import com.mutex.ai.dto.ChatSessionSummary;
import com.mutex.ai.model.ChatMessage;
import com.mutex.ai.model.ChatSession;
import com.mutex.ai.model.CodeChunk;
import com.mutex.ai.repository.ChatSessionRepository;
import com.mutex.common.dto.PageResponse;
import com.mutex.common.exception.ApiException;
import com.mutex.common.pagination.PageSpec;
import com.mutex.common.pagination.ReactivePageService;
import com.mutex.common.util.EncryptionUtil;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.model.LlmOption;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.project.service.CandidateProjectReadinessService;
import com.mutex.recruiter.service.RecruiterMcpServerService;
import com.mutex.project.service.ProjectSessionService;
import com.mutex.ai.service.llm.LlmApi;
import com.mutex.ai.service.llm.LlmApiFactory;
import com.mutex.ai.service.llm.LlmMessageChunk;
import com.mutex.ai.service.mcp.McpClient;
import com.mutex.ai.service.mcp.McpService;
import com.mutex.ai.service.mcp.McpToolMapper;
import com.mutex.storage.R2StorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class AiChatService {
    private static final int MAX_HISTORY = 10;

    private final ChatSessionRepository chatSessionRepository;
    private final ProjectSessionRepository projectSessionRepository;
    private final ProjectRepository projectRepository;
    private final CodeIndexingService codeIndexingService;
    private final CandidateProjectReadinessService candidateProjectReadinessService;
    private final LlmApiFactory llmApiFactory;
    private final WebClient.Builder webClientBuilder;
    private final R2StorageService r2StorageService;
    private final EncryptionUtil encryptionUtil;
    private final McpService mcpService;
    private final RecruiterMcpServerService recruiterMcpServerService;
    private final TokenQuotaService tokenQuotaService;
    private final ReactivePageService reactivePageService;

    public Flux<String> sendMessage(String projectId, String userId, ChatRequest request) {
        return sendMessage(projectId, userId, request, null);
    }

    public Flux<String> sendMessage(
            String projectId,
            String userId,
            ChatRequest request,
            String tenantId) {
        return Flux.defer(() -> {
            log.info(
                    "AI chat request started: session={}, option={}",
                    projectId,
                    request.llmOptionId());
            return requireActiveCandidateSession(
                            projectId,
                            userId,
                            tenantId)
                    .flatMapMany(candidateContext -> {
                        ProjectSession projectSession = candidateContext.session();
                        Project project = candidateContext.project();
                        Mono<String> contextMono = codeIndexingService
                                .findRelevantChunks(
                                        projectId,
                                        projectSession.getTenantId(),
                                        request.message())
                                .map(relevantChunks ->
                                        buildProjectContext(relevantChunks));

                        return contextMono.flatMapMany(context ->
                                resolveSession(
                                        projectId,
                                        projectSession.getTenantId(),
                                        userId,
                                        request.chatSessionId(),
                                        request.llmOptionId())
                                        .flatMapMany(session -> {
                                        LlmOption selectedOption = null;
                                        if (project.getLlmOptions() != null && request.llmOptionId() != null) {
                                            selectedOption = project.getLlmOptions().stream()
                                                    .filter(opt -> request.llmOptionId().equals(opt.getId()))
                                                    .findFirst().orElse(null);
                                        }

                                        LlmOption finalSelectedOption = selectedOption;
                                        if (finalSelectedOption != null) {
                                            session.setLlmOptionId(
                                                    finalSelectedOption.getId());
                                        }
                                        String skillArchiveKey = finalSelectedOption != null ? finalSelectedOption.getSkillArchiveKey() : null;

                                        return fetchAndParseSkillZip(skillArchiveKey).flatMapMany(skillRules -> {
                                            if (finalSelectedOption == null
                                                    || finalSelectedOption.getProvider() == null
                                                    || !hasConfiguredCredential(finalSelectedOption)) {
                                                return Flux.error(new ApiException("AI Model is not configured for this project.", org.springframework.http.HttpStatus.BAD_REQUEST));
                                            }

                                            LlmOption runtimeOption;
                                            try {
                                                runtimeOption = withDecryptedCredential(finalSelectedOption);
                                            } catch (RuntimeException error) {
                                                log.error(
                                                        "Failed to decrypt the configured AI credential for project {}",
                                                        projectId);
                                                return Flux.error(new ApiException(
                                                        "AI Model credential could not be loaded.",
                                                        org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR));
                                            }

                                            String model = finalSelectedOption.getModel();
                                            if (model == null || model.isEmpty()) {
                                                return Flux.error(new ApiException("AI Model name is missing from configuration.", org.springframework.http.HttpStatus.BAD_REQUEST));
                                            }

                                            Double temperature = finalSelectedOption.getTemperature();

                                            String finalSysPrompt =
                                                    CandidatePromptPolicy.build(
                                                            project,
                                                            context,
                                                            finalSelectedOption.getSystemPrompt(),
                                                            skillRules);

                                            String finalModel = model;
                                            Double finalTemp = temperature;
                                            String sysPromptToUse = finalSysPrompt;

                                            List<Map<String, Object>> messages = buildMessages(
                                                    session,
                                                    request.message());
                                            
                                            // The client might override the model if allowed, but here we strictly use the configured one
                                            String actualModel = finalModel;

                                            LlmApi llmApi = llmApiFactory.createClient(runtimeOption, webClientBuilder);

                                            return initializeMcpClient(
                                                    runtimeOption,
                                                    project)
                                                .flatMapMany(mcpContainer -> {
                                                    McpClient mcpClient = mcpContainer.mcpClient;
                                                    List<Map<String, Object>> rawTools = mcpContainer.tools;
                                                    return runAgenticLoop(
                                                            llmApi,
                                                            mcpClient,
                                                            messages,
                                                            sysPromptToUse,
                                                            actualModel,
                                                            finalTemp,
                                                            rawTools,
                                                            projectSession,
                                                            runtimeOption,
                                                            session,
                                                            request.message(),
                                                            0)
                                                        .doFinally(signalType -> {
                                                            if (mcpClient != null) {
                                                                mcpClient.close();
                                                            }
                                                        });
                                                });
                                        });
                                        })
                        );
                    })
                    .doOnComplete(() -> log.info(
                            "AI chat response completed: session={}",
                            projectId))
                    .doOnError(error -> log.warn(
                            "AI chat request failed: session={}, reason={}",
                            projectId,
                            error.getClass().getSimpleName()));
        });
    }

    private Mono<CandidateAiContext> requireActiveCandidateSession(
            String projectId,
            String userId) {
        return requireActiveCandidateSession(projectId, userId, null);
    }

    private Mono<CandidateAiContext> requireActiveCandidateSession(
            String projectId,
            String userId,
            String tenantId) {
        Mono<ProjectSession> sessionLookup = tenantId == null
                || tenantId.isBlank()
                ? projectSessionRepository.findById(projectId)
                : projectSessionRepository.findByIdAndTenantId(
                        projectId,
                        tenantId);
        return sessionLookup
                .switchIfEmpty(Mono.error(ApiException.notFound(
                        "Project not found")))
                .flatMap(project -> {
                    if (!userId.equalsIgnoreCase(
                            project.getCandidateEmail())) {
                        return Mono.error(ApiException.forbidden(
                                "Access denied to this candidate session."));
                    }
                    if (!ProjectSessionService.isActiveAt(
                            project,
                            LocalDateTime.now())) {
                        return Mono.error(ApiException.forbidden(
                                "This interview session is no longer active."));
                    }
                    return projectRepository.findByIdAndTenantId(
                                    project.getProjectId(),
                                    project.getTenantId())
                            .switchIfEmpty(Mono.error(ApiException.notFound(
                                    "Challenge not found")))
                            .flatMap(candidateProjectReadinessService::requireReady)
                            .map(readyChallenge -> new CandidateAiContext(
                                    project,
                                    readyChallenge));
                });
    }

    private boolean hasConfiguredCredential(LlmOption option) {
        return (option.getApiKey() != null && !option.getApiKey().isBlank())
                || (option.getEncryptedApiKey() != null
                && !option.getEncryptedApiKey().isBlank());
    }

    private LlmOption withDecryptedCredential(LlmOption option) {
        String apiKey = option.getApiKey();
        if ((apiKey == null || apiKey.isBlank())
                && option.getEncryptedApiKey() != null
                && !option.getEncryptedApiKey().isBlank()) {
            apiKey = encryptionUtil.decrypt(option.getEncryptedApiKey());
        }
        String mcpConfig = option.getMcpConfig();
        if ((mcpConfig == null || mcpConfig.isBlank())
                && option.getEncryptedMcpConfig() != null
                && !option.getEncryptedMcpConfig().isBlank()) {
            mcpConfig = encryptionUtil.decrypt(option.getEncryptedMcpConfig());
        }
        return option.toBuilder()
                .apiKey(apiKey)
                .encryptedApiKey(null)
                .mcpConfig(mcpConfig)
                .encryptedMcpConfig(null)
                .build();
    }

    private static class McpContainer {
        public final McpClient mcpClient;
        public final List<Map<String, Object>> tools;
        public McpContainer(McpClient mcpClient, List<Map<String, Object>> tools) {
            this.mcpClient = mcpClient;
            this.tools = tools;
        }
    }

    private Mono<McpContainer> initializeMcpClient(
            LlmOption option,
            Project project) {
        if (option == null
                || option.getCapabilities() == null
                || !option.getCapabilities().contains("action")
                || option.getAllowedTools() == null
                || option.getAllowedTools().isEmpty()) {
            return Mono.just(new McpContainer(null, new ArrayList<>()));
        }

        Mono<LlmOption> resolvedOption;
        if (option.getMcpServerId() != null
                && !option.getMcpServerId().isBlank()) {
            resolvedOption = recruiterMcpServerService.resolveRuntime(
                            option.getMcpServerId(),
                            project.getTenantId(),
                            project.getOwnerId(),
                            option.getAllowedTools())
                    .map(runtime -> option.toBuilder()
                            .mcpConfig(runtime.mcpConfig())
                            .allowedTools(runtime.allowedTools())
                            .build());
        } else if (option.getMcpConfig() != null
                && !option.getMcpConfig().isBlank()) {
            resolvedOption = Mono.just(option);
        } else {
            return Mono.just(new McpContainer(null, new ArrayList<>()));
        }

        return resolvedOption.flatMap(resolved -> {
            Set<String> allowedNames = Set.copyOf(
                    resolved.getAllowedTools());
            return mcpService.connect(resolved.getMcpConfig())
                .map(mcpSession -> {
                    List<Map<String, Object>> selectedTools = mcpSession.tools().stream()
                            .filter(tool -> tool.get("name") instanceof String name
                                    && allowedNames.contains(name))
                            .toList();
                    if (selectedTools.isEmpty()) {
                        mcpSession.close();
                        throw new ApiException(
                                "The selected action tools are no longer available.",
                                org.springframework.http.HttpStatus.BAD_GATEWAY);
                    }
                    return new McpContainer(mcpSession.client(), selectedTools);
                });
        })
                .onErrorMap(error -> {
                    log.warn(
                            "Action tools are unavailable because MCP initialization failed: {}",
                            error.getMessage());
                    return error instanceof ApiException
                            ? error
                            : new ApiException(
                                    "Configured action tools are currently unavailable.",
                                    org.springframework.http.HttpStatus.BAD_GATEWAY);
                });
    }

    private Flux<String> runAgenticLoop(LlmApi llmApi, McpClient mcpClient,
                                        List<Map<String, Object>> messages, String systemPrompt,
                                        String model, Double temperature, List<Map<String, Object>> mcpToolsRaw,
                                        ProjectSession projectSession, LlmOption option,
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

        Set<String> executableToolNames = mcpToolsRaw == null
                ? Set.of()
                : mcpToolsRaw.stream()
                        .map(tool -> tool.get("name"))
                        .filter(String.class::isInstance)
                        .map(String.class::cast)
                        .collect(Collectors.toUnmodifiableSet());
        List<Map<String, Object>> providerTools = tools;

        return tokenQuotaService.reserve(
                        projectSession,
                        option,
                        messages,
                        systemPrompt,
                        providerTools)
                .flatMapMany(reservation -> collectUsableResponse(
                                llmApi.streamChat(
                                        messages,
                                        systemPrompt,
                                        model,
                                        temperature,
                                        providerTools,
                                        reservation.reservedOutputTokens()),
                                reservation)
                        .onErrorResume(
                                AiChatService::isEmptyProviderResponse,
                                error -> {
                                    log.warn(
                                            "Recovering AI provider response after a reasoning-only generation");
                                    return collectUsableResponse(
                                            recoveryStream(
                                                    llmApi,
                                                    messages,
                                                    systemPrompt,
                                                    model,
                                                    temperature,
                                                    providerTools,
                                                    reservation.reservedOutputTokens(),
                                                    depth),
                                            reservation);
                                })
                        .onErrorResume(error -> tokenQuotaService.release(reservation)
                                .then(Mono.error(error)))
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
                        if (mcpClient == null
                                || toolCall.getToolCallName() == null
                                || !executableToolNames.contains(toolCall.getToolCallName())) {
                            return Flux.error(ApiException.forbidden(
                                    "The model attempted to use a tool that was not selected."));
                        }
                        Map<String, Object> args = new HashMap<>();
                        try {
                            if (toolCall.getToolCallArgs() != null && !toolCall.getToolCallArgs().isEmpty()) {
                                args = new com.fasterxml.jackson.databind.ObjectMapper().readValue(toolCall.getToolCallArgs(), Map.class);
                            }
                        } catch (Exception e) {
                            log.error("Failed to parse tool arguments", e);
                        }
                        
                        final LlmMessageChunk finalToolCall = toolCall;
                        appendAssistantToolCall(
                                messages,
                                llmApi,
                                finalToolCall,
                                args,
                                fullResponse.toString(),
                                depth);
                        
                        return mcpClient.callTool(finalToolCall.getToolCallName(), args)
                                .flatMapMany(toolResult -> {
                                    appendToolResult(
                                            messages,
                                            llmApi,
                                            finalToolCall,
                                            toolResult,
                                            depth);
                                    return runAgenticLoop(
                                            llmApi, mcpClient, messages, systemPrompt,
                                            model, temperature, mcpToolsRaw,
                                            projectSession, option, session,
                                            originalUserMessage, depth + 1);
                                })
                                .onErrorResume(e -> {
                                    appendToolResult(
                                            messages,
                                            llmApi,
                                            finalToolCall,
                                            Map.of("error", String.valueOf(e.getMessage())),
                                            depth);
                                    return runAgenticLoop(
                                            llmApi, mcpClient, messages, systemPrompt,
                                            model, temperature, mcpToolsRaw,
                                            projectSession, option, session,
                                            originalUserMessage, depth + 1);
                                });
                    } else {
                        return saveMessage(session, originalUserMessage, "user")
                                .then(saveAssistantMessage(session, fullResponse.toString()))
                                .thenMany(Flux.fromIterable(chunks).mapNotNull(LlmMessageChunk::getContent));
                    }
                }));
    }

    private Mono<List<LlmMessageChunk>> collectUsableResponse(
            Flux<LlmMessageChunk> stream,
            TokenQuotaService.Reservation reservation) {
        return stream.collectList()
                .flatMap(chunks -> {
                    boolean hasUsableResponse = chunks.stream()
                            .anyMatch(chunk -> chunk.isToolCall()
                                    || (chunk.getContent() != null
                                    && !chunk.getContent().isBlank()));
                    if (!hasUsableResponse) {
                        return Mono.error(new ApiException(
                                "The AI provider returned an empty response.",
                                org.springframework.http.HttpStatus.BAD_GATEWAY,
                                "AI_PROVIDER_EMPTY_RESPONSE"));
                    }

                    Integer actualInput = chunks.stream()
                            .map(LlmMessageChunk::getInputTokens)
                            .filter(java.util.Objects::nonNull)
                            .max(Integer::compareTo)
                            .orElse(null);
                    Integer actualOutput = chunks.stream()
                            .map(LlmMessageChunk::getOutputTokens)
                            .filter(java.util.Objects::nonNull)
                            .max(Integer::compareTo)
                            .orElse(null);
                    String generatedText = chunks.stream()
                            .map(LlmMessageChunk::getContent)
                            .filter(java.util.Objects::nonNull)
                            .collect(Collectors.joining());
                    return tokenQuotaService.reconcile(
                                    reservation,
                                    actualInput,
                                    actualOutput,
                                    generatedText)
                            .thenReturn(chunks);
                });
    }

    private Flux<LlmMessageChunk> recoveryStream(
            LlmApi llmApi,
            List<Map<String, Object>> messages,
            String systemPrompt,
            String model,
            Double temperature,
            List<Map<String, Object>> tools,
            Integer maxOutputTokens,
            int depth) {
        String recoveryInstruction = depth > 0
                ? "\n\nA tool result is already available. Return a concise visible final answer based on that result. Do not end with internal reasoning only."
                : "\n\nReturn either one valid tool call or a concise visible final answer. Do not end with internal reasoning only.";
        String recoveryPrompt = (systemPrompt == null ? "" : systemPrompt)
                + recoveryInstruction;
        if (llmApi instanceof com.mutex.ai.service.llm.OpenRouterApi openRouter) {
            return openRouter.streamChatWithoutReasoning(
                    messages,
                    recoveryPrompt,
                    model,
                    temperature,
                    tools,
                    maxOutputTokens);
        }
        return llmApi.streamChat(
                messages,
                recoveryPrompt,
                model,
                temperature,
                tools,
                maxOutputTokens);
    }

    private static boolean isEmptyProviderResponse(Throwable error) {
        return error instanceof ApiException apiException
                && "AI_PROVIDER_EMPTY_RESPONSE".equals(
                        apiException.getCode());
    }

    private void appendAssistantToolCall(
            List<Map<String, Object>> messages,
            LlmApi llmApi,
            LlmMessageChunk toolCall,
            Map<String, Object> arguments,
            String text,
            int depth) {
        String callId = toolCallId(toolCall, depth);
        if (llmApi instanceof com.mutex.ai.service.llm.ClaudeApi) {
            List<Map<String, Object>> content = new ArrayList<>();
            if (text != null && !text.isBlank()) {
                content.add(Map.of("type", "text", "text", text));
            }
            content.add(Map.of(
                    "type", "tool_use",
                    "id", callId,
                    "name", toolCall.getToolCallName(),
                    "input", arguments));
            messages.add(Map.of("role", "assistant", "content", content));
            return;
        }
        if (llmApi instanceof com.mutex.ai.service.llm.GeminiApi) {
            Map<String, Object> message = new HashMap<>();
            message.put("role", "model");
            if (text != null && !text.isBlank()) {
                message.put("content", text);
            }
            message.put("geminiFunctionCall", Map.of(
                    "name", toolCall.getToolCallName(),
                    "args", arguments));
            messages.add(message);
            return;
        }

        Map<String, Object> assistantMessage = new HashMap<>();
        assistantMessage.put("role", "assistant");
        if (text != null && !text.isBlank()) {
            assistantMessage.put("content", text);
        }
        assistantMessage.put("tool_calls", List.of(Map.of(
                "id", callId,
                "type", "function",
                "function", Map.of(
                        "name", toolCall.getToolCallName(),
                        "arguments", toolCall.getToolCallArgs() != null
                                ? toolCall.getToolCallArgs()
                                : "{}"))));
        messages.add(assistantMessage);
    }

    private void appendToolResult(
            List<Map<String, Object>> messages,
            LlmApi llmApi,
            LlmMessageChunk toolCall,
            Map<String, Object> result,
            int depth) {
        String callId = toolCallId(toolCall, depth);
        String serializedResult;
        try {
            serializedResult = new com.fasterxml.jackson.databind.ObjectMapper()
                    .writeValueAsString(result);
        } catch (Exception ignored) {
            serializedResult = "{}";
        }

        if (llmApi instanceof com.mutex.ai.service.llm.ClaudeApi) {
            messages.add(Map.of(
                    "role", "user",
                    "content", List.of(Map.of(
                            "type", "tool_result",
                            "tool_use_id", callId,
                            "content", serializedResult))));
            return;
        }
        if (llmApi instanceof com.mutex.ai.service.llm.GeminiApi) {
            messages.add(Map.of(
                    "role", "user",
                    "geminiFunctionResponse", Map.of(
                            "name", toolCall.getToolCallName(),
                            "response", result)));
            return;
        }
        messages.add(Map.of(
                "role", "tool",
                "tool_call_id", callId,
                "name", toolCall.getToolCallName(),
                "content", serializedResult));
    }

    private String toolCallId(LlmMessageChunk toolCall, int depth) {
        return toolCall.getToolCallId() != null
                && !toolCall.getToolCallId().isBlank()
                ? toolCall.getToolCallId()
                : "mutex-tool-call-" + depth;
    }

    public Mono<ChatSession> getHistory(String projectId, String userId) {
        return getHistory(projectId, userId, null);
    }

    public Mono<ChatSession> getHistory(
            String projectId,
            String userId,
            String tenantId) {
        return requireActiveCandidateSession(projectId, userId, tenantId)
                .flatMap(context -> getLatestOrCreateSession(
                        projectId,
                        context.session().getTenantId(),
                        userId,
                        null));
    }

    public Mono<List<ChatSessionSummary>> listSessions(
            String projectId,
            String userId) {
        return listSessions(projectId, userId, (String) null);
    }

    public Mono<List<ChatSessionSummary>> listSessions(
            String projectId,
            String userId,
            String tenantId) {
        return requireActiveCandidateSession(projectId, userId, tenantId)
                .flatMapMany(context -> chatSessionRepository
                        .findAllByTenantIdAndProjectSessionIdAndCandidateEmail(
                                context.session().getTenantId(),
                                projectId,
                                userId))
                .map(ChatSessionSummary::from)
                .collectList();
    }

    public Mono<PageResponse<ChatSessionSummary>> listSessions(
            String projectId,
            String userId,
            PageSpec pageSpec) {
        return listSessions(projectId, userId, pageSpec, null);
    }

    public Mono<PageResponse<ChatSessionSummary>> listSessions(
            String projectId,
            String userId,
            PageSpec pageSpec,
            String tenantId) {
        return requireActiveCandidateSession(projectId, userId, tenantId)
                .flatMap(context -> Mono.defer(() -> {
                    Query query = new Query(new Criteria().andOperator(
                            Criteria.where("active").is(1),
                            Criteria.where("tenantId")
                                    .is(context.session().getTenantId()),
                            Criteria.where("projectSessionId").is(projectId),
                            Criteria.where("candidateEmail").is(userId)));
                    if (!pageSpec.search().isBlank()) {
                        query.addCriteria(Criteria.where("title")
                                .regex(pageSpec.searchPattern()));
                    }
                    return reactivePageService.find(
                            query,
                            pageSpec,
                            ChatSession.class);
                }))
                .map(result -> result.map(ChatSessionSummary::from));
    }

    public Mono<ChatSession> createSession(
            String projectId,
            String userId,
            String llmOptionId) {
        return createSession(projectId, userId, llmOptionId, null);
    }

    public Mono<ChatSession> createSession(
            String projectId,
            String userId,
            String llmOptionId,
            String tenantId) {
        return requireActiveCandidateSession(projectId, userId, tenantId)
                .flatMap(candidateContext -> {
                    Project project = candidateContext.project();
                    if (llmOptionId != null
                            && !llmOptionId.isBlank()
                            && (project.getLlmOptions() == null
                            || project.getLlmOptions().stream().noneMatch(
                                    option -> llmOptionId.equals(
                                            option.getId())))) {
                        return Mono.error(ApiException.badRequest(
                                "The selected AI model is unavailable."));
                    }
                    return chatSessionRepository.save(newSession(
                            projectId,
                            candidateContext.session().getTenantId(),
                            userId,
                            llmOptionId));
                });
    }

    public Mono<ChatSession> getSession(
            String projectId,
            String userId,
            String chatSessionId) {
        return getSession(projectId, userId, chatSessionId, null);
    }

    public Mono<ChatSession> getSession(
            String projectId,
            String userId,
            String chatSessionId,
            String tenantId) {
        return requireActiveCandidateSession(projectId, userId, tenantId)
                .flatMap(context ->
                        chatSessionRepository.findOwnedByIdAndTenantId(
                        chatSessionId,
                        context.session().getTenantId(),
                        projectId,
                        userId))
                .switchIfEmpty(Mono.error(ApiException.notFound(
                        "AI chat not found.")));
    }

    public Mono<Void> clearHistory(String projectId, String userId) {
        return clearHistory(projectId, userId, null);
    }

    public Mono<Void> clearHistory(
            String projectId,
            String userId,
            String tenantId) {
        return requireActiveCandidateSession(projectId, userId, tenantId)
                .flatMapMany(context -> chatSessionRepository
                        .findAllByTenantIdAndProjectSessionIdAndCandidateEmail(
                                context.session().getTenantId(),
                                projectId,
                                userId))
                .next()
                .flatMap(session -> {
                    session.setMessages(new ArrayList<>());
                    session.setTitle("New chat");
                    session.setUpdatedAt(LocalDateTime.now());
                    return chatSessionRepository.save(session);
                })
                .then();
    }

    private Mono<ChatSession> resolveSession(
            String projectId,
            String tenantId,
            String userId,
            String chatSessionId,
            String llmOptionId) {
        if (chatSessionId != null && !chatSessionId.isBlank()) {
            return chatSessionRepository.findOwnedByIdAndTenantId(
                            chatSessionId,
                            tenantId,
                            projectId,
                            userId)
                    .switchIfEmpty(Mono.error(ApiException.notFound(
                            "AI chat not found.")));
        }
        return getLatestOrCreateSession(
                projectId,
                tenantId,
                userId,
                llmOptionId);
    }

    private Mono<ChatSession> getLatestOrCreateSession(
            String projectId,
            String tenantId,
            String userId,
            String llmOptionId) {
        return chatSessionRepository
                .findAllByProjectSessionIdAndCandidateEmail(
                        projectId,
                        userId)
                .filter(chat -> tenantId.equals(chat.getTenantId()))
                .next()
                .switchIfEmpty(Mono.defer(() ->
                        chatSessionRepository.save(newSession(
                                projectId,
                                tenantId,
                                userId,
                                llmOptionId))));
    }

    private ChatSession newSession(
            String projectId,
            String tenantId,
            String userId,
            String llmOptionId) {
        LocalDateTime now = LocalDateTime.now();
        return ChatSession.builder()
                .tenantId(tenantId)
                .projectSessionId(projectId)
                .candidateEmail(userId)
                .title("New chat")
                .llmOptionId(llmOptionId)
                .messages(new ArrayList<>())
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    private Mono<ChatSession> saveMessage(ChatSession session, String content, String role) {
        ChatMessage msg = ChatMessage.builder()
                .role(role)
                .content(content)
                .timestamp(LocalDateTime.now())
                .build();
        List<ChatMessage> messages = session.getMessages() == null
                ? new ArrayList<>()
                : new ArrayList<>(session.getMessages());
        if ("user".equals(role)
                && messages.isEmpty()
                && (session.getTitle() == null
                || session.getTitle().isBlank()
                || "New chat".equals(session.getTitle()))) {
            session.setTitle(buildChatTitle(content));
        }
        messages.add(msg);
        if (messages.size() > MAX_HISTORY * 2) {
            messages = messages.subList(messages.size() - MAX_HISTORY * 2, messages.size());
        }
        session.setMessages(messages);
        session.setUpdatedAt(LocalDateTime.now());
        return chatSessionRepository.save(session);
    }

    private String buildChatTitle(String content) {
        String normalized = content == null
                ? ""
                : content.replaceAll("\\s+", " ").trim();
        if (normalized.isBlank()) {
            return "New chat";
        }
        return normalized.length() <= 64
                ? normalized
                : normalized.substring(0, 61) + "...";
    }

    private Mono<ChatSession> saveAssistantMessage(ChatSession session, String content) {
        return saveMessage(session, content, "assistant");
    }

    private String buildProjectContext(List<CodeChunk> relevantChunks) {
        StringBuilder sb = new StringBuilder();
        if (!relevantChunks.isEmpty()) {
            sb.append("Relevant project code selected by semantic search:\n");
            relevantChunks.forEach(chunk -> {
                sb.append("\n--- ").append(chunk.getFilePath())
                        .append(" (chunk ").append(chunk.getChunkIndex()).append(") ---\n`\n");
                sb.append(chunk.getContent()).append("\n`\n");
            });
        }
        return sb.toString();
    }

    private List<Map<String, Object>> buildMessages(
            ChatSession session,
            String userMessage) {
        List<Map<String, Object>> messages = new ArrayList<>();

        List<ChatMessage> history = session.getMessages();
        int start = Math.max(0, history.size() - MAX_HISTORY);
        for (int i = start; i < history.size(); i++) {
            ChatMessage msg = history.get(i);
            messages.add(Map.of("role", msg.getRole(), "content", msg.getContent()));
        }
        messages.add(Map.of("role", "user", "content", userMessage));
        return messages;
    }

    private Mono<String> fetchAndParseSkillZip(String skillArchiveKey) {
        if (skillArchiveKey == null || skillArchiveKey.isEmpty()) {
            return Mono.just("");
        }
        return Mono.fromCallable(() -> {
            StringBuilder rules = new StringBuilder();
            try (java.io.InputStream r2Stream = r2StorageService.getFileStream(skillArchiveKey);
                 java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(r2Stream)) {
                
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

    private record CandidateAiContext(
            ProjectSession session,
            Project project) {
    }

}
