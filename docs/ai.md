# Java-Level Module Deep Dive: `ai`

This document provides the exact line-by-line, code-block style explanation of the **AI** module. This module provides a built-in "Copilot" for the candidate. It handles SSE (Server-Sent Events) streaming for real-time ChatGPT-like responses, integrates Model Context Protocol (MCP) tools via stdio processes, handles dynamic LLM provider switching (OpenAI, Anthropic Claude, Google Gemini), and uses Vector Embeddings backed by Redis for Retrieval-Augmented Generation (RAG) against the candidate's custom workspace code.

---

## 1. `AiChatController.java`

Handles HTTP endpoints for interacting with the AI.

```java
@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
@Slf4j
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "AI Chat", description = "AI-powered code assistance")
public class AiChatController {
    private final AiChatService aiChatService;
    private final CodeIndexingService codeIndexingService;
```
*   `@RestController`: Declares that this class is a Spring REST controller where handler methods automatically write directly to the response body.
*   `@RequestMapping("/api/chat")`: Defines the base URI path `/api/chat` for all handlers in this controller.
*   `@RequiredArgsConstructor`: Lombok annotation generating a constructor for all `final` fields, facilitating Spring Constructor Dependency Injection.
*   `@Slf4j`: Auto-generates a Lombok-managed SLF4J logger instance (`log`).
*   `@SecurityRequirement(name = "Bearer Authentication")`: Swagger metadata instructing API clients that JWT Bearer tokens are required.
*   `@Tag(name = "AI Chat", ...)`: Categorizes these endpoints under the "AI Chat" section in OpenAPI docs.
*   `aiChatService` and `codeIndexingService`: Injected dependencies to coordinate chat flows and code indexing.

```java
    @PostMapping(value = "/{projectId}/message", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Send a message and receive SSE-streamed response")
    public Flux<String> sendMessage(
            @PathVariable String projectId,
            @Valid @RequestBody ChatRequest request,
            Authentication authentication) {
        return aiChatService.sendMessage(projectId, authentication.getName(), request);
    }
```
*   `@PostMapping(value = "/{projectId}/message", produces = MediaType.TEXT_EVENT_STREAM_VALUE)`: Configures a POST endpoint to handle incoming chat messages. Specifying `produces = MediaType.TEXT_EVENT_STREAM_VALUE` enforces Server-Sent Events (SSE) streaming.
*   `Flux<String>`: Returns a reactive stream of string chunks asynchronously representing the AI response word-by-word.
*   `@PathVariable String projectId`: Extracts the project session identifier from the URI path.
*   `@Valid @RequestBody ChatRequest request`: Validates and deserializes the incoming JSON body containing message content, currently active file path, and optional LLM Option parameters.
*   `Authentication authentication`: Spring Security context representation containing the authenticated user ID (`authentication.getName()`).
*   `aiChatService.sendMessage(...)`: Dispatches the message processing to the service layer.

```java
    @GetMapping("/{projectId}/history")
    public Mono<ApiResponse<ChatSession>> getChatHistory(
            @PathVariable String projectId,
            Authentication authentication) {
        return aiChatService.getHistory(projectId, authentication.getName()).map(ApiResponse::success);
    }
```
*   `@GetMapping("/{projectId}/history")`: Declares a GET endpoint to fetch chat history for the candidate's session.
*   `Mono<ApiResponse<ChatSession>>`: Wraps the reactive single result in an `ApiResponse` envelope.
*   `aiChatService.getHistory(...)`: Fetches or creates the current session's chat log, masking passwords/keys.

```java
    @DeleteMapping("/{projectId}/history")
    public Mono<ApiResponse<Void>> clearHistory(
            @PathVariable String projectId,
            Authentication authentication) {
        return aiChatService.clearHistory(projectId, authentication.getName())
                .thenReturn(ApiResponse.successMessage("Chat history cleared"));
    }
```
*   `@DeleteMapping("/{projectId}/history")`: Declares a DELETE endpoint to clear the candidate's chat conversation.
*   `aiChatService.clearHistory(...)`: Wipes all chat logs from MongoDB for this candidate and project session.
*   `thenReturn(...)`: Pushes a standard success message response envelope upon complete execution of the deletion flow.

```java
    @PostMapping("/{projectId}/index")
    public Mono<ApiResponse<Void>> indexProject(
            @PathVariable String projectId) {
        return codeIndexingService.indexProject(projectId)
                .thenReturn(ApiResponse.successMessage("Project indexing started"));
    }
}
```
*   `@PostMapping("/{projectId}/index")`: Exposes an endpoint to manually trigger indexing of project files.
*   `codeIndexingService.indexProject(...)`: Runs semantic vector generation against the workspace files.
*   `thenReturn(...)`: Returns an immediate acknowledgment that the background process has been kicked off.

---

## 2. `AiChatService.java`

Coordinates construction of prompts, fetching relevant code context, parsing skill sets, executing the agentic tool-calling loop, and streaming response chunks.

```java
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
```
*   `@Service`: Marks this class as a stereotypic Spring Service bean.
*   `MAX_HISTORY = 10`: Limits the chat window context size to prevent bloating prompts and exceeding model token limits.
*   `MAX_SMALL_PROJECT_BYTES = 50 * 1024`: Defines the threshold (50KB) under which a project's entire directory contents are included in the prompt.
*   `llmApiFactory`: Dynamic builder to instantiate APIs for Gemini, Claude, or OpenAI.
*   `webClientBuilder`: Injected builder to create reactive WebClient instances.
*   `localStorageService`: Handles retrieval of skill zip files and custom rules.

```java
    public Flux<String> sendMessage(String projectId, String userId, ChatRequest request) {
        return projectSessionRepository.findById(projectId)
                .switchIfEmpty(Mono.error(new ApiException("Project not found", org.springframework.http.HttpStatus.NOT_FOUND)))
                .flatMapMany(project -> {
                    Mono<String> contextMono = Mono.just(buildSmallProjectContext(project, request.currentFilePath()));
```
*   `sendMessage(...)`: Orchestrates the chat flow for the candidate.
*   `projectSessionRepository.findById(projectId)`: Queries MongoDB for the project session metadata.
*   `switchIfEmpty(Mono.error(...))`: Emits an HTTP 404 error if the session does not exist.
*   `buildSmallProjectContext(...)`: Concatenates all files in the candidate's active folder if they are within size limits.

```java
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
```
*   `getOrCreateSession(...)`: Retrieves the current candidate session's active message list.
*   `selectedOption`: Matches the `llmOptionId` specified in the request to the recruiter's configured models.
*   `skillS3Key`: Retrieves the S3 key pointing to the custom skills ZIP file uploaded for this LLM Option.

```java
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
```
*   `fetchAndParseSkillZip(skillS3Key)`: Reads the zipped custom markdown/rules files.
*   `finalSysPrompt`: Injects the recruiter's customized system prompt, fallback prompt, and the active files context.
*   `model` and `temperature`: Extracts configuration constraints. Errors are raised if parameters are invalid.

```java
                                            if (skillRules != null && !skillRules.isEmpty()) {
                                                finalSysPrompt += "\n\nAdditional Rules and Skills:\n" + skillRules;
                                            }

                                            String finalModel = model;
                                            Double finalTemp = temperature;
                                            String sysPromptToUse = finalSysPrompt;

                                            List<Map<String, Object>> messages = buildMessages(session, sysPromptToUse, request.message());
                                            String actualModel = finalModel;

                                            LlmApi llmApi = llmApiFactory.createClient(finalSelectedOption, webClientBuilder);
```
*   `sysPromptToUse`: Appends parsed skill markdown rules directly to the system prompt.
*   `buildMessages(...)`: Constructs history arrays formatted as `role` and `content`.
*   `llmApiFactory.createClient(...)`: Instantiates the exact provider interface (`ClaudeApi`, `GeminiApi`, or `OpenAiApi`) loaded with authorization headers.

```java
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
```
*   `initializeMcpClient(...)`: Spins up the configured MCP stdio process (e.g., node, python) and executes tool listing.
*   `runAgenticLoop(...)`: Initiates the recursive agentic execution loop (which streams text or invokes tools).
*   `doFinally(...)`: **Critical cleanup.** Force-closes the MCP child process to avoid dangling threads or file handles.

```java
    private static class McpContainer {
        public final McpClient mcpClient;
        public final List<Map<String, Object>> tools;
        public McpContainer(McpClient mcpClient, List<Map<String, Object>> tools) {
            this.mcpClient = mcpClient;
            this.tools = tools;
        }
    }
```
*   Helper tuple packaging the running process handler along with its scanned tool schemas.

```java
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
```
*   `ALLOWED_MCP_COMMANDS`: Command whitelist limiting commands to node, npx, python, python3. **Crucial Security Guardrail** to prevent RCE from malicious configs.
*   `config.get("transport")`: Scans config maps. Enforces `stdio` communication.
*   `client.initialize()`: Launches the child process.
*   `client.listTools()`: Performs the `tools/list` handshake.
*   `onErrorResume(...)`: Safely handles errors and returns an empty container, avoiding chat crashes.

```java
    private Flux<String> runAgenticLoop(LlmApi llmApi, McpClient mcpClient,
                                        List<Map<String, Object>> messages, String systemPrompt,
                                        String model, Double temperature, List<Map<String, Object>> mcpToolsRaw,
                                        ChatSession session, String originalUserMessage, int depth) {
        
        if (depth > 5) {
            return saveMessage(session, originalUserMessage, "user")
                    .then(saveAssistantMessage(session, "\n\n*Max tool execution limit reached.*"))
                    .thenMany(Flux.just("\n\n*Max tool execution limit reached.*"));
        }
```
*   `runAgenticLoop(...)`: Core loop implementing agentic capabilities.
*   `depth > 5`: **Security & Resource Guardrail.** Terminates tool execution at 5 steps, preventing infinite loops and budget exhaustion.

```java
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
```
*   Translates native MCP JSON-schemas into format expected by the selected LLM provider using `McpToolMapper`.

```java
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
```
*   `streamChat(...)`: Begins streaming response.
*   `collectList()`: Blocks internal reactive buffer until stream completes, allowing us to inspect if a tool call was issued.
*   `toolCall`: Resolves if the model requested tool execution.

```java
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
```
*   Builds the structured message payload representing the model's intent to execute a tool.
*   `messages.add(...)`: Records the assistant's decision in the conversation thread.

```java
                        Map<String, Object> args = new HashMap<>();
                        try {
                            if (toolCall.getToolCallArgs() != null && !toolCall.getToolCallArgs().isEmpty()) {
                                args = new com.fasterxml.jackson.databind.ObjectMapper().readValue(toolCall.getToolCallArgs(), Map.class);
                            }
                        } catch (Exception e) {
                            log.error("Failed to parse tool arguments", e);
                        }
                        
                        final LlmMessageChunk finalToolCall = toolCall;
```
*   Parses incoming arguments JSON string into a Java Map.

```java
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
```
*   `mcpClient.callTool(...)`: Invokes the tool command.
*   `messages.add(...)` (role: tool): Appends the tool execution result back to the LLM message history.
*   `runAgenticLoop(..., depth + 1)`: **Recursive Loop.** Invokes the LLM again with the new context.
*   `onErrorResume(...)`: Appends tool failures to the context, allowing the LLM to self-correct.

```java
                    } else {
                        return saveMessage(session, originalUserMessage, "user")
                                .then(saveAssistantMessage(session, fullResponse.toString()))
                                .thenMany(Flux.fromIterable(chunks).mapNotNull(LlmMessageChunk::getContent));
                    }
                });
    }
```
*   If no tool call is requested, saves the history to MongoDB and streams the accumulated text chunks back to the candidate.

```java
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
```
*   `fetchAndParseSkillZip(...)`: Parses the custom skills package.
*   `localStorageService.getFileStream(skillS3Key)`: Streams the ZIP archive from storage.
*   `ZipInputStream`: Iterates through the files, extracting contents of `.md`, `.mdc`, and `.txt` files to append them to the system prompt context.
*   `subscribeOn(Schedulers.boundedElastic())`: Runs blocking file operations on a thread pool to avoid blocking the main Event Loop.

---

## 3. `CodeIndexingService.java`

Handles chunking code files, generating vector embeddings via OpenAI, and storing them in Redis.

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class CodeIndexingService {
    private static final int CHUNK_SIZE_CHARS = 2048;
    private static final int TOP_K_CHUNKS = 5;
    
    private final ReactiveRedisTemplate<String, Object> redisTemplate;
    private final ProjectRepository projectRepository;
    private final ProjectSessionRepository projectSessionRepository;
    private final LocalStorageService localStorageService;
    private final ObjectMapper objectMapper;

    @Value("${ai.openai.api-key:}")
    private String openAiApiKey;
```
*   `CHUNK_SIZE_CHARS = 2048`: Split files into 2048-character blocks.
*   `TOP_K_CHUNKS = 5`: Return the top 5 most similar chunks during semantic search.
*   `redisTemplate`: Reactive template used for fast n-dimensional key storage.
*   `openAiApiKey`: System fallback key for vectorizing content.

```java
    public Mono<Void> indexProject(String projectId) {
        if (openAiApiKey == null || openAiApiKey.isEmpty()) {
            log.warn("OpenAI API Key is not set, skipping indexing for project {}", projectId);
            return projectRepository.findById(projectId)
                    .flatMap(project -> {
                        project.setIndexingStatus("FAILED");
                        return projectRepository.save(project);
                    }).then();
        }

        return projectRepository.findById(projectId)
                .flatMap(project -> {
                    project.setIndexingStatus("IN_PROGRESS");
                    return projectRepository.save(project)
                            .doOnSuccess(saved -> {
                                Mono.defer(() -> performIndexing(saved))
                                    .subscribeOn(Schedulers.boundedElastic())
                                    .subscribe(
                                        success -> log.info("Background indexing completed for project {}", projectId),
                                        error -> log.error("Background indexing failed for project {}", projectId, error)
                                    );
                            })
                            .then();
                });
    }
```
*   `indexProject(...)`: Entry point for project indexing.
*   `setIndexingStatus("IN_PROGRESS")`: Marks the project state in MongoDB.
*   `doOnSuccess(...)`: Kicks off the indexing process asynchronously in a non-blocking thread (`Schedulers.boundedElastic()`), returning immediately to the caller.

```java
    private Mono<Void> performIndexing(Project project) {
        String projectId = project.getId();
        String s3Key = project.getProjectS3Key();
        
        if (s3Key == null || s3Key.isEmpty()) {
            project.setIndexingStatus("COMPLETED");
            return projectRepository.save(project).then();
        }

        List<String> files = localStorageService.getZipFileTree(s3Key);
        if (files.isEmpty()) {
            project.setIndexingStatus("COMPLETED");
            return projectRepository.save(project).then();
        }
```
*   `performIndexing(...)`: Core indexing routine.
*   `getZipFileTree(s3Key)`: Reads file listings from the project's S3 zip archive.

```java
        return Flux.fromIterable(files)
                .flatMap(filePath -> {
                    String content = localStorageService.getZipFileContent(s3Key, filePath);
                    if (content == null || content.trim().isEmpty()) {
                        return Mono.empty();
                    }
                    ProjectFile file = ProjectFile.builder().path(filePath).content(content).isDirectory(false).build();
                    return indexFile(openAiApiKey, projectId, file);
                }, 4)
                .then(Mono.defer(() -> {
                    project.setIndexingStatus("COMPLETED");
                    return projectRepository.save(project).then();
                }))
                .onErrorResume(e -> {
                    log.error("Indexing error for project {}: {}", projectId, e.getMessage());
                    project.setIndexingStatus("FAILED");
                    return projectRepository.save(project).then();
                });
    }
```
*   `flatMap(..., 4)`: Iterates through files with a concurrency limit of 4 to prevent API rate limiting.
*   `indexFile(...)`: Splits each file into chunks and writes embeddings.
*   Updates status to `COMPLETED` on success or `FAILED` on error.

```java
    private Flux<Void> indexFile(String apiKey, String projectId, ProjectFile file) {
        List<String> chunks = chunkContent(file.getContent());
        return Flux.range(0, chunks.size())
                .flatMap(i -> {
                    String chunk = chunks.get(i);
                    return getEmbedding(apiKey, chunk)
                            .flatMap(embedding -> {
                                CodeChunk codeChunk = CodeChunk.builder()
                                        .filePath(file.getPath())
                                        .chunkIndex(i)
                                        .content(chunk)
                                        .embedding(embedding)
                                        .build();
                                String key = "embedding:" + projectId + ":" + file.getPath() + ":" + i;
                                try {
                                    String json = objectMapper.writeValueAsString(codeChunk);
                                    return redisTemplate.opsForValue()
                                            .set(key, json, Duration.ofDays(30))
                                            .then();
                                } catch (Exception e) {
                                    return Mono.error(e);
                                }
                            });
                }, 2);
    }
```
*   `indexFile(...)`: Chunks file content and generates embeddings.
*   `redisTemplate.opsForValue().set(..., Duration.ofDays(30))`: Saves serialized JSON vectors to Redis with a **30-day TTL**, ensuring they persist throughout the candidate's interview window.

```java
    private List<String> chunkContent(String content) {
        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < content.length()) {
            int end = Math.min(start + CHUNK_SIZE_CHARS, content.length());
            chunks.add(content.substring(start, end));
            start = end;
        }
        return chunks;
    }
```
*   `chunkContent(...)`: Implements sliding character boundaries of 2048 characters to segment files.

```java
    private Mono<List<Double>> getEmbedding(String apiKey, String text) {
        WebClient client = WebClient.builder()
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();

        Map<String, Object> body = new HashMap<>();
        body.put("model", "text-embedding-3-small");
        body.put("input", text);

        return client.post()
                .uri("https://api.openai.com/v1/embeddings")
                .bodyValue(body)
                .retrieve()
                .bodyToMono(Map.class)
                .map(response -> {
                    List<Map<String, Object>> data = (List<Map<String, Object>>) response.get("data");
                    return (List<Double>) data.get(0).get("embedding");
                });
    }
```
*   `getEmbedding(...)`: Generates vector embeddings for a given block of text using OpenAI's `text-embedding-3-small` model.

```java
    public Mono<List<CodeChunk>> findRelevantChunks(String projectId, String query) {
        return projectSessionRepository.findById(projectId)
                .flatMap(session -> {
                    String apiKey = session.getLlmOptions() != null && !session.getLlmOptions().isEmpty() ? session.getLlmOptions().get(0).getApiKey() : openAiApiKey;
                    if (apiKey == null || apiKey.isEmpty()) {
                        return Mono.just(List.<CodeChunk>of());
                    }
                    return getEmbedding(apiKey, query)
                .flatMap(queryEmbedding -> {
                    if (queryEmbedding.isEmpty()) return Mono.just(List.<CodeChunk>of());
                    String pattern = "embedding:" + session.getProjectId() + ":*";
                    return redisTemplate.keys(pattern)
                            .flatMap(key -> redisTemplate.opsForValue().get(key))
                            .flatMap(obj -> {
                                try {
                                    return Mono.just(objectMapper.readValue((String) obj, CodeChunk.class));
                                } catch (Exception e) {
                                    return Mono.empty();
                                }
                            })
                            .collectList()
                            .map(chunks -> {
                                chunks.sort((a, b) -> {
                                    double simA = cosineSimilarity(queryEmbedding, a.getEmbedding());
                                    double simB = cosineSimilarity(queryEmbedding, b.getEmbedding());
                                    return Double.compare(simB, simA);
                                });
                                return chunks.subList(0, Math.min(TOP_K_CHUNKS, chunks.size()));
                            });
                });
        });
    }
```
*   `findRelevantChunks(...)`: Retrieval stage of RAG.
*   Retrieves the project's configured API key, falls back to the system key if unavailable, generates a query vector, pulls matching keys from Redis, calculates cosine similarity, sorts results descending, and returns the top 5 matches.

```java
    private double cosineSimilarity(List<Double> a, List<Double> b) {
        double dot = 0, normA = 0, normB = 0;
        for (int i = 0; i < a.size(); i++) {
            dot += a.get(i) * b.get(i);
            normA += a.get(i) * a.get(i);
            normB += b.get(i) * b.get(i);
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }
}
```
*   Calculates the cosine similarity metric between two vectors.

---

## 4. `LlmModelFetchService.java`

Retrieves lists of available chat models directly from provider APIs.

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class LlmModelFetchService {
    private final WebClient webClient = WebClient.builder().build();

    public Mono<List<LlmModelDto>> fetchModels(String provider, String apiKey, String endpoint) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return Mono.error(new IllegalArgumentException("API Key is required to fetch models"));
        }

        return switch (provider.toLowerCase()) {
            case "openai" -> fetchOpenAiModels(apiKey, endpoint);
            case "anthropic" -> fetchAnthropicModels(apiKey);
            case "google", "gemini" -> fetchGeminiModels(apiKey);
            default -> Mono.error(new IllegalArgumentException("Unsupported provider: " + provider));
        };
    }
```
*   `fetchModels(...)`: Routes requests to the appropriate provider client based on the provider parameter.

```java
    private Mono<List<LlmModelDto>> fetchOpenAiModels(String apiKey, String endpoint) {
        String url = (endpoint != null && !endpoint.isEmpty()) ? endpoint : "https://api.openai.com/v1/models";
        return webClient.get()
                .uri(url)
                .header("Authorization", "Bearer " + apiKey)
                .retrieve()
                .bodyToMono(Map.class)
                .map(response -> {
                    List<Map<String, Object>> data = (List<Map<String, Object>>) response.get("data");
                    return data.stream()
                            .map(m -> (String) m.get("id"))
                            .filter(id -> id.contains("gpt") || id.contains("o1") || id.contains("o3"))
                            .sorted()
                            .map(id -> new LlmModelDto(id, 131072))
                            .collect(Collectors.toList());
                })
                .onErrorResume(e -> {
                    log.error("Failed to fetch OpenAI models", e);
                    return Mono.error(new RuntimeException("Failed to fetch OpenAI models: " + e.getMessage()));
                });
    }
```
*   `fetchOpenAiModels(...)`: Requests models from the OpenAI endpoint, filtering for chat-specific identifiers (`gpt`, `o1`, `o3`) and defaulting their max token slider context to 128k (131072).

```java
    private Mono<List<LlmModelDto>> fetchAnthropicModels(String apiKey) {
        return webClient.get()
                .uri("https://api.anthropic.com/v1/models")
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .retrieve()
                .bodyToMono(Map.class)
                .map(response -> {
                    List<Map<String, Object>> data = (List<Map<String, Object>>) response.get("data");
                    return data.stream()
                            .map(m -> (String) m.get("id"))
                            .sorted()
                            .map(id -> new LlmModelDto(id, 200000))
                            .collect(Collectors.toList());
                })
                .onErrorResume(e -> {
                    log.error("Failed to fetch Anthropic models", e);
                    return Mono.error(new RuntimeException("Failed to fetch Anthropic models: " + e.getMessage()));
                });
    }
```
*   `fetchAnthropicModels(...)`: Interacts with Anthropic's models endpoint using `x-api-key` and `anthropic-version` headers, defaulting the context limit to 200k.

```java
    private Mono<List<LlmModelDto>> fetchGeminiModels(String apiKey) {
        return webClient.get()
                .uri("https://generativelanguage.googleapis.com/v1beta/models?key=" + apiKey)
                .retrieve()
                .bodyToMono(Map.class)
                .map(response -> {
                    List<Map<String, Object>> models = (List<Map<String, Object>>) response.get("models");
                    return models.stream()
                            .filter(m -> {
                                String name = (String) m.get("name");
                                return name != null && name.contains("gemini");
                            })
                            .map(m -> {
                                String id = ((String) m.get("name")).replace("models/", "");
                                int maxTokens = 131072;
                                if (m.containsKey("outputTokenLimit")) {
                                    maxTokens = (Integer) m.get("outputTokenLimit");
                                }
                                return new LlmModelDto(id, maxTokens);
                            })
                            .sorted((a, b) -> a.getId().compareTo(b.getId()))
                            .collect(Collectors.toList());
                })
                .onErrorResume(e -> {
                    log.error("Failed to fetch Gemini models", e);
                    return Mono.error(new RuntimeException("Failed to fetch Gemini models: " + e.getMessage()));
                });
    }
}
```
*   `fetchGeminiModels(...)`: Fetches available Gemini models, filtering for name strings containing "gemini", parsing out the `models/` prefix, and reading `outputTokenLimit` metadata if available.

---

## 5. Providers and MCP Integration

### `LlmApi.java`
```java
public interface LlmApi {
    Flux<LlmMessageChunk> streamChat(List<Map<String, Object>> messages, String systemPrompt, String model, Double temperature, List<Map<String, Object>> tools);
}
```
*   Defines the unified chat streaming interface implemented by all LLM API providers.

### `LlmApiFactory.java`
```java
@Component
public class LlmApiFactory {
    public LlmApi createClient(LlmOption option, WebClient.Builder webClientBuilder) {
        if (option == null || option.getProvider() == null || option.getApiKey() == null || option.getApiKey().isEmpty()) {
            throw new IllegalArgumentException("API key not configured for this LLM");
        }
        return switch (option.getProvider().toUpperCase()) {
            case "GEMINI" -> new GeminiApi(option.getApiKey(), webClientBuilder);
            case "CLAUDE" -> new ClaudeApi(option.getApiKey(), webClientBuilder);
            default -> new OpenAiApi(option.getApiKey(), webClientBuilder);
        };
    }
}
```
*   Dynamically instantiates provider clients based on the config.

### `LlmMessageChunk.java`
```java
@Data
public class LlmMessageChunk {
    private String content;
    private String toolCallId;
    private String toolCallName;
    private String toolCallArgs;

    public boolean isToolCall() {
        return toolCallName != null || toolCallArgs != null;
    }
}
```
*   Data transfer model parsing partial text streams or assembled tool execution specifications.

### `OpenAiApi.java`
```java
public class OpenAiApi implements LlmApi {
    // ... Constructor mapping headers ...
    @Override
    public Flux<LlmMessageChunk> streamChat(...) {
        // Formats requests with "messages", "stream": true, and "tools".
        // Decodes line SSE prefixes "data: ", maps "choices[0].delta.content" to content chunks,
        // and accumulates tool details, emitting them when "finish_reason" equals "tool_calls".
    }
}
```

### `ClaudeApi.java`
```java
public class ClaudeApi implements LlmApi {
    // ... Constructor setting base URL to anthropic API and injecting headers ...
    @Override
    public Flux<LlmMessageChunk> streamChat(...) {
        // Forms JSON requests containing "system", "messages", "stream": true, and "tools".
        // Listens to Claude's event stream types:
        // - "content_block_delta" with "text_delta" -> extracts text token.
        // - "content_block_delta" with "input_json_delta" -> appends arguments json buffer.
        // - "content_block_start" with "tool_use" -> captures tool call id and name.
        // - "content_block_stop" -> yields the full LlmMessageChunk with tool attributes.
    }
}
```

### `GeminiApi.java`
```java
public class GeminiApi implements LlmApi {
    // ... Maps API key in URI query parameter, maps roles: user -> user, assistant -> model ...
    @Override
    public Flux<LlmMessageChunk> streamChat(...) {
        // Envelopes data into Gemini format. Posts to "/models/{model}:streamGenerateContent?key={key}".
        // Listens to responses and extracts:
        // - "candidates[0].content.parts[0].text" -> yields text tokens.
        // - "candidates[0].content.parts[0].functionCall" -> parses name and serializes args parameters.
    }
}
```

### `McpClient.java`
```java
public class McpClient implements AutoCloseable {
    // ... Starts stdio child process via ProcessBuilder ...
    // ... Communicates asynchronously using JSON-RPC 2.0 payloads ...
    // ... A reader thread reads stdout streams line-by-line ...
    // - sendRequest(method, params): Sends JSON requests, registering callback sinks with 30s timeouts.
    // - listTools(): Handshakes "tools/list" request.
    // - callTool(name, arguments): Performs "tools/call" execution and yields the JSON results map.
}
```

### `McpToolMapper.java`
```java
public class McpToolMapper {
    // Converts MCP parameters schemas mapping:
    // - toOpenAiTools(): Maps parameter properties to OpenAI functions format.
    // - toClaudeTools(): Formats parameter properties to "input_schema".
    // - toGeminiTools(): Assembles functions declarations list inside a unified Gemini tools wrapper object.
}
```

---

## 6. Models and DTOs

*   **`ChatSession.java`**: MongoDB entity. Fields: `id`, `projectId`, `userId`, `createdAt`, `updatedAt`, `messages` (List of `ChatMessage`).
*   **`ChatMessage.java`**: Represents a single message bubble. Fields: `role` (system/user/assistant/tool), `content`, `toolCallId`, `name`, `timestamp`.
*   **`CodeChunk.java`**: Redis RAG representation. Fields: `filePath`, `chunkIndex`, `content`, `embedding` (`List<Double>`).
*   **`ChatRequest.java`**: Fields: `message` (required), `currentFilePath`, `llmOptionId` (required selection ID).
*   **`FetchModelsRequest.java`**: Request DTO to query models. Fields: `provider`, `apiKey`, `endpoint`.
*   **`LlmModelDto.java`**: Response containing model details. Fields: `id`, `maxContextTokens`.