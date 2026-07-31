# Java-Level Module Deep Dive: `ai`

Last reviewed: 2026-07-31

This document provides the code-level explanation of the **AI** module. This module provides a built-in "Copilot" for the candidate. It handles SSE (Server-Sent Events) streaming for real-time ChatGPT-like responses, integrates Model Context Protocol (MCP) tools via stdio processes, handles dynamic LLM provider switching (OpenAI, OpenRouter, Anthropic Claude, Google Gemini), and uses durable MongoDB embeddings with Atlas Vector Search for Retrieval-Augmented Generation (RAG) against the candidate's custom workspace code.

---

## Current OpenRouter integration

- Recruiter AI Settings submits `{ provider: "openrouter", apiKey }` to the authenticated `POST /api/recruiter/llm/models/fetch` endpoint.
- `LlmModelFetchService` calls the fixed official `https://openrouter.ai/api/v1/models?output_modalities=text` URL with Bearer authentication and `X-OpenRouter-Title: Mutex`.
- The service uses a catalog-specific `WebClient` with an 8 MiB response ceiling. Non-success responses are consumed once and translated without exposing the provider response body: invalid keys/credits/permissions are form-level errors, 429 remains rate-limit feedback, and provider/network failures return 502.
- An OpenRouter 401 is intentionally mapped to local HTTP 400. Local HTTP 401 is reserved for the recruiter's Mutex session, and returning it for an upstream provider key would incorrectly trigger frontend logout.
- The idempotent OpenRouter catalog GET retries one `WebClientRequestException` after 500 ms. The retry filter excludes provider HTTP statuses and preserves the original transport exception when exhausted; chat completions and tool calls do not inherit this retry.
- Model IDs are returned unchanged because OpenRouter requires provider-qualified slugs such as `openai/gpt-4o` or `google/gemini-...`.
- Model discovery returns separate input/context and output/completion metadata. OpenRouter input uses `context_length`; output prefers `top_provider.max_completion_tokens` and otherwise uses a conservative bounded fallback.
- `OpenRouterApi` extends `OpenAiApi` with the fixed `https://openrouter.ai/api/v1` base. It reuses the normalized OpenAI chat-completions SSE and tool-call parser. `LlmSsePayload` accepts both original `data:` frames and WebClient-decoded JSON while ignoring completion/metadata-only events.
- `LlmApiFactory` recognizes `OPENROUTER` explicitly. It also recognizes the actual frontend values `ANTHROPIC` and `GOOGLE` as aliases for the Claude and Gemini adapters.
- Recruiter project create/update now carries `llmOptions`. Raw keys are encrypted with `EncryptionUtil` before persistence and cleared from the stored object. Because credential fields are omitted from JSON responses, update preserves existing encrypted material by stable option ID when a sanitized option is saved again.
- Candidate-session creation snapshots encrypted credentials. `AiChatService` decrypts only a short-lived runtime copy before constructing the provider client.
- OpenRouter has two deliberately separate credential paths. The ignored global `OPENROUTER_API_KEY` is used only for system code indexing and semantic query embeddings. Recruiter-provided OpenRouter keys remain encrypted, project-scoped chat settings and are never substituted for the system indexing credential.

Security note: both raw and encrypted embedded credential fields are excluded
from normal project HTTP serialization and Lombok diagnostic strings.
`FetchModelsRequest.apiKey` is also excluded from diagnostic strings. The only
readback is the recruiter-only project/option credential endpoint, which checks
project ownership before decrypting the original API key for the edit form.
Encryption still depends on a strong ignored `ENCRYPTION_KEY`; never use the
tracked example/default value in a deployed environment.

## Current token, capability, MCP, and skills contract

This section is authoritative when an older code excerpt later in this deep dive differs.

- Each project `LlmOption` stores `inputTokenLimit`, `outputTokenLimit`, exactly one capability mode in the existing array field, an optional recruiter `systemPrompt`, encrypted write-only MCP configuration, selected `allowedTools`, and optional `skillArchiveKey`. Sanitized updates preserve encrypted credentials by stable option ID. System prompts are trimmed at the project write boundary, blank input is cleared, and non-blank input is limited to 8,000 characters.
- Candidate-session creation snapshots the project options. Chat runtime reads limits from that database snapshot; a candidate request cannot choose or raise them.
- `TokenQuotaService` uses Redis keys scoped to candidate project-session and stable LLM-option identity. Before every provider request, an atomic Lua script rejects exhausted input/output, reserves output to prevent concurrent overspend, and sets expiry through the assessment deadline plus a cleanup buffer.
- Input preflight conservatively includes system/project/skills context, bounded history, tool schemas, and prior tool results. Reservations reconcile to provider usage metadata where available; UTF-8 size is the safe fallback.
- The remaining reserved output value is passed into the actual request: OpenAI/OpenRouter and Claude use `max_tokens`; Gemini uses `generationConfig.maxOutputTokens`. The former hard-coded `2048` is no longer used.
- OpenAI/OpenRouter request streaming usage, Claude reads `message_start`/`message_delta` usage, and Gemini reads `usageMetadata`.
- Provider/transport failures propagate as sanitized errors so the in-flight Redis reservation can be released; they are not saved or counted as artificial assistant text.
- Capability mode is an enforcement input. `ProjectService.normalizeExclusiveCapabilities` writes exactly `["text"]` or `["action"]`: missing state becomes text, legacy dual state becomes action, and unsupported values fail validation. Text-only never initializes MCP or advertises tools, even if configuration is stored. Action Model includes normal text generation and advertises only live MCP tools whose names also appear in persisted `allowedTools`.
- `POST /api/recruiter/llm/tools/discover` validates the supported stdio JSON configuration, starts the MCP server, returns tool names/descriptions, and closes it. Unselected tool calls are rejected before execution.
- OpenAI/OpenRouter, Claude, and Gemini use provider-native tool-call and tool-result follow-up message formats.
- `POST /api/recruiter/projects/{projectId}/skills/upload` accepts an owner-authorized ZIP. Markdown, MDC, and text entries become additional instructions only through the selected option.
- MCP command validation and argument bounds are guardrails, not a process sandbox. Deployment must restrict executable packages and process filesystem/network authority.
- `CandidatePromptPolicy` wraps project context, the selected LLM option's recruiter system prompt, skills, retrieval, and tool data with immutable confidentiality rules. The composed value is passed as the provider-native system instruction on every candidate request and repeated agentic tool iteration. Recruiter text can add challenge-specific behavior and guardrails but cannot override the surrounding platform policy. Candidate responses must not reveal hidden/system prompts, environment-variable names or values, dotenv content, credentials, secrets, tool definitions, security controls, or platform internals; `LlmOptionPublic` omits the recruiter prompt.
- The same immutable policy requires every candidate-facing provider response to
  be valid GitHub-Flavored Markdown. It asks for useful headings/lists, Markdown
  tables for structured comparisons, sparing bold emphasis, inline code, and
  language-tagged fenced code while prohibiting raw HTML and whole-response
  code fences. The format rule is repeated after untrusted prompt sections so
  recruiter/project/skill text cannot override it.
- Candidate AI history is multi-threaded in the existing `chat_sessions`
  collection. `GET /api/chat/{projectSessionId}/sessions` returns owned
  summaries ordered by latest update, `POST .../sessions` creates an independent
  thread, and `GET .../sessions/{chatSessionId}` opens one owned thread.
  `ChatRequest.chatSessionId` binds streaming and bounded provider history to
  that thread. The legacy `/history` route resolves the latest thread for
  compatibility.
- Every thread stores a generated first-prompt title and its latest
  `llmOptionId`. Repository queries always include project-session ID, candidate
  user ID, and active state; a guessed cross-candidate thread ID returns 404.
  `/api/chat/**` is explicitly restricted to `CANDIDATE`.
- `CodeIndexingService` excludes dotenv, credential, certificate/private-key, dependency, and editor-metadata paths. A run is `COMPLETED` only after at least one non-empty embedding is persisted in MongoDB and the Atlas Vector Search index is queryable; sharing also requires a positive `indexedChunkCount` and a usable current-model Mongo document.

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
```
*   `@RestController`: Declares that this class is a Spring REST controller where handler methods automatically write directly to the response body.
*   `@RequestMapping("/api/chat")`: Defines the base URI path `/api/chat` for all handlers in this controller.
*   `@RequiredArgsConstructor`: Lombok annotation generating a constructor for all `final` fields, facilitating Spring Constructor Dependency Injection.
*   `@Slf4j`: Auto-generates a Lombok-managed SLF4J logger instance (`log`).
*   `@SecurityRequirement(name = "Bearer Authentication")`: Swagger metadata instructing API clients that JWT Bearer tokens are required.
*   `@Tag(name = "AI Chat", ...)`: Categorizes these endpoints under the "AI Chat" section in OpenAPI docs.
*   `aiChatService`: Injected dependency for authenticated chat/history flows. Project preparation is not exposed from this candidate/chat controller.

```java
    @PostMapping(value = "/{projectId}/message", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Send a message and receive SSE-streamed response")
    public Flux<ServerSentEvent<ChatStreamChunk>> sendMessage(
            @PathVariable String projectId,
            @Valid @RequestBody ChatRequest request,
            Authentication authentication) {
        return aiChatService.sendMessage(projectId, authentication.getName(), request)
                .map(chunk -> ServerSentEvent.builder(new ChatStreamChunk(chunk))
                        .event("message")
                        .build());
    }
```
*   `@PostMapping(value = "/{projectId}/message", produces = MediaType.TEXT_EVENT_STREAM_VALUE)`: Configures a POST endpoint to handle incoming chat messages. Specifying `produces = MediaType.TEXT_EVENT_STREAM_VALUE` enforces Server-Sent Events (SSE) streaming.
*   `Flux<ServerSentEvent<ChatStreamChunk>>`: Frames every generated text chunk as an explicit named SSE event. The JSON `content` field preserves leading spaces/newlines that raw SSE string payloads can otherwise interpret as framing.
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

Project preparation is owner-scoped under the recruiter controller:

```java
@PostMapping("/projects/{projectId}/index")
public Mono<ApiResponse<Project>> indexProject(
        @PathVariable String projectId,
        Authentication authentication) {
    String recruiterId = authentication.getName();
    return projectService.getProjectById(projectId, recruiterId)
            .then(codeIndexingService.indexProject(projectId))
            .then(projectService.getProjectById(projectId, recruiterId))
            .map(project -> ApiResponse.success("Project indexing started", project));
}
```

The initial owned-project lookup is the authorization boundary. There is no generic `/api/chat/{projectId}/index` mutation. A project ZIP upload starts the normal full background index; this endpoint is the explicit full retry. Recruiter file update/delete also triggers a full project embedding replacement, while final Save prepares Docker without repeating indexing.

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
    private final R2StorageService r2StorageService;
```
*   `@Service`: Marks this class as a stereotypic Spring Service bean.
*   `MAX_HISTORY = 10`: Limits the chat window context size to prevent bloating prompts and exceeding model token limits.
*   `MAX_SMALL_PROJECT_BYTES = 50 * 1024`: Defines the threshold (50KB) under which a project's entire directory contents are included in the prompt.
*   `llmApiFactory`: Dynamic builder to instantiate APIs for Gemini, Claude, OpenAI, or OpenRouter.
*   `webClientBuilder`: Injected builder to create reactive WebClient instances.
*   `r2StorageService`: Retrieves project/skill ZIP objects from the configured Cloudflare R2 bucket.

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
                                        String skillArchiveKey = finalSelectedOption != null ? finalSelectedOption.getSkillArchiveKey() : null;
```
*   `getOrCreateSession(...)`: Retrieves the current candidate session's active message list.
*   Candidate-session validation uses the shared canonical `ACTIVE` plus future fixed-deadline predicate, matching terminal, interview chat, execution, and screen signalling. A manually lowercased `active` value and a future-deadline legacy `SUBMITTED` row are normalized by the candidate workspace/read path rather than causing AI-only `403` responses.
*   Ordinary Submit leaves the session `ACTIVE`, so it must not clear AI
    threads, reject a subsequent message, or return `Candidate chat is no
    longer active`. Explicit Finish Test, timeout, expiry, revocation, or tenant
    deactivation remains authoritative and blocks new candidate AI requests.
*   `selectedOption`: Matches the `llmOptionId` specified in the request to the recruiter's configured models.
*   `skillArchiveKey`: R2 key for the custom skills ZIP uploaded for this LLM option.

```java
                                        return fetchAndParseSkillZip(skillArchiveKey).flatMapMany(skillRules -> {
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
*   `fetchAndParseSkillZip(skillArchiveKey)`: Reads the zipped custom markdown/rules files.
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
*   `llmApiFactory.createClient(...)`: Instantiates the exact provider interface (`ClaudeApi`, `GeminiApi`, `OpenAiApi`, or `OpenRouterApi`) loaded with provider-appropriate authorization headers.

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
    private Mono<McpContainer> initializeMcpClient(LlmOption option) {
        if (option == null
                || option.getCapabilities() == null
                || !option.getCapabilities().contains("action")
                || option.getMcpConfig() == null
                || option.getAllowedTools() == null
                || option.getAllowedTools().isEmpty()) {
            return Mono.just(new McpContainer(null, new ArrayList<>()));
        }
        Set<String> selected = Set.copyOf(option.getAllowedTools());
        return mcpService.connect(option.getMcpConfig())
                .map(session -> new McpContainer(
                        session.client(),
                        session.tools().stream()
                                .filter(tool -> selected.contains(tool.get("name")))
                                .toList()))
                .onErrorReturn(new McpContainer(null, new ArrayList<>()));
    }
```
*   The command whitelist limits the first executable name to node/npx/python/python3, but it is only a guardrail and does not prevent arbitrary package/script behavior. Current parsing/lifecycle lives in `McpService`.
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
        return tokenQuotaService
                .reserve(projectSession, option, messages, systemPrompt, tools)
                .flatMapMany(reservation -> llmApi.streamChat(
                                messages, systemPrompt, model, temperature, tools,
                                reservation.reservedOutputTokens())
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
*   `reserve(...)`: Atomically checks cumulative input/output use and reserves the remaining output budget before provider I/O.
*   `streamChat(...)`: Begins streaming with the Redis-reserved runtime output maximum.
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
```
*   `fetchAndParseSkillZip(...)`: Parses the custom skills package.
*   `r2StorageService.getFileStream(skillArchiveKey)`: Streams the ZIP archive from Cloudflare R2.
*   `ZipInputStream`: Iterates through the files, extracting contents of `.md`, `.mdc`, and `.txt` files to append them to the system prompt context.
*   `subscribeOn(Schedulers.boundedElastic())`: Runs blocking file operations on a thread pool to avoid blocking the main Event Loop.

---

## 3. `CodeIndexingService.java`

Handles chunking safe project code files, generating vector embeddings through OpenRouter with `nvidia/nemotron-3-embed-1b:free`, storing them in MongoDB, and querying them through project-filtered Atlas Vector Search.

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class CodeIndexingService {
    private static final int CHUNK_SIZE_CHARS = 2048;
    private static final int TOP_K_CHUNKS = 5;
    private static final int CONTEXT_CHUNKS_EACH_SIDE = 5;
    
    private final ProjectRepository projectRepository;
    private final ProjectSessionRepository projectSessionRepository;
    private final R2StorageService r2StorageService;
    private final ReactiveMongoTemplate mongoTemplate;
    private final MongoVectorIndexService mongoVectorIndexService;

    @Value("${ai.openrouter.embedding-api-key:}")
    private String openRouterEmbeddingApiKey;

    @Value("${ai.openrouter.embedding-model:nvidia/nemotron-3-embed-1b:free}")
    private String embeddingModel;
```
*   `CHUNK_SIZE_CHARS = 2048`: Split files into 2048-character blocks.
*   `TOP_K_CHUNKS = 5`: Select the top 5 semantic hits.
*   `CONTEXT_CHUNKS_EACH_SIDE = 5`: Expand every hit with up to five chunks before and after it from the same file.
*   `mongoTemplate`: Persists `ProjectEmbedding` documents and executes `$vectorSearch`.
*   `mongoVectorIndexService`: Creates/updates the shared Atlas vector index and waits until it is queryable.
*   `openRouterEmbeddingApiKey`: System-only OpenRouter credential for vectorizing indexed content and retrieval queries. It is not a recruiter chat key.
*   `embeddingModel`: The single model used for both stored chunks and query vectors.

```java
    public Mono<Void> indexProject(String projectId) {
        return projectRepository.findById(projectId)
                .flatMap(project -> {
                    project.setIndexingStatus("IN_PROGRESS");
                    return projectRepository.save(project)
                            .doOnSuccess(saved -> {
                                Mono.defer(() -> performIndexing(saved))
                                    .subscribeOn(Schedulers.boundedElastic())
                                    .onErrorResume(error -> markIndexingFailed(saved, error))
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
*   `doOnSuccess(...)`: Kicks off the indexing process asynchronously on bounded elastic and returns immediately. Outer failures are also persisted as `FAILED`.

```java
    private Mono<Void> performIndexing(Project project) {
        String projectId = project.getId();
        String s3Key = project.getProjectArchiveKey();

        return clearProjectIndex(projectId)
                .then(Mono.defer(() -> {
                    // Missing archive/key and an empty safe-file list fail here.
                    return r2StorageService.getZipFileTree(s3Key)
                            .map(files -> files.stream()
                                    .filter(CodeIndexingService::isSafeForAiContext)
                                    .toList())
                            .flatMapMany(Flux::fromIterable)
                            .flatMap(filePath -> r2StorageService
                                    .getZipFileContent(s3Key, filePath)
                                    .filter(content -> !content.isBlank())
                                    .flatMapMany(content -> indexFile(
                                            openRouterEmbeddingApiKey,
                                            projectId,
                                            ProjectFile.builder()
                                                    .path(filePath)
                                                    .content(content)
                                                    .isDirectory(false)
                                                    .build())), 4)
                            .reduce(0L, Long::sum)
                            .flatMap(count -> count > 0
                                    ? markIndexingCompleted(project, count)
                                    : Mono.error(new IllegalStateException(
                                            "No usable semantic chunks were created.")));
                }))
                .onErrorResume(error -> markIndexingFailed(project, error));
```
*   `performIndexing(...)`: Core indexing routine.
*   `clearProjectIndex(...)`: Deletes every `project_embeddings` document with the project ID before rebuilding.
*   Only safe file paths are read; dotenv, credential, certificate/private-key, dependency, and editor metadata are excluded.
*   No archive, empty/sensitive-only input, a missing system embedding key, provider/storage failure, zero persisted vectors, or an unavailable Atlas Vector Search index transitions to `FAILED`. Partial Mongo documents are deleted and `COMPLETED` stores the positive chunk count only after the vector index is queryable.

*   `flatMap(..., 4)`: Reads and indexes files with a concurrency limit of 4 to avoid blocking the event loop or overloading the embedding provider.
*   `indexFile(...)`: Splits each file into chunks and writes embeddings.
*   Updates status to `COMPLETED` on success or `FAILED` on error.

```java
    private Flux<Long> indexFile(String projectId, ProjectFile file) {
        List<String> chunks = chunkContent(file.getContent());
        return Flux.range(0, chunks.size())
                .flatMap(i -> {
                    String chunk = chunks.get(i);
                    return getEmbedding(chunk)
                            .flatMap(embedding -> {
                                ProjectEmbedding stored = ProjectEmbedding.builder()
                                        .projectId(projectId)
                                        .fileName(fileName(file.getPath()))
                                        .filePath(file.getPath())
                                        .chunkIndex(i)
                                        .content(chunk)
                                        .embeddingModel(embeddingModel)
                                        .fileEmbedding(embedding)
                                        .build();
                                return mongoTemplate.insert(stored).thenReturn(1L);
                            });
                }, 2);
    }
```
*   `indexFile(...)`: Chunks file content and generates embeddings.
*   Each chunk becomes one durable `project_embeddings` document containing the project ID, file name/path, chunk number, source content, model ID, and `fileEmbedding` vector.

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
    private Mono<List<Double>> getEmbedding(String text) {
        WebClient client = WebClient.builder()
                .defaultHeader(HttpHeaders.AUTHORIZATION,
                        "Bearer " + openRouterEmbeddingApiKey)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();

        Map<String, Object> body = new HashMap<>();
        body.put("model", "nvidia/nemotron-3-embed-1b:free");
        body.put("input", text);
        body.put("encoding_format", "float");

        return client.post()
                .uri("https://openrouter.ai/api/v1/embeddings")
                .bodyValue(body)
                .retrieve()
                .bodyToMono(Map.class)
                .map(response -> {
                    List<Map<String, Object>> data = (List<Map<String, Object>>) response.get("data");
                    return (List<Double>) data.get(0).get("embedding");
                });
    }
```
*   `getEmbedding(...)`: Generates float vector embeddings through OpenRouter using `nvidia/nemotron-3-embed-1b:free`.

```java
    public Mono<List<CodeChunk>> findRelevantChunks(
            String projectSessionId,
            String query) {
        return projectSessionRepository.findById(projectSessionId)
                .flatMap(session -> {
                    if (openRouterEmbeddingApiKey == null
                            || openRouterEmbeddingApiKey.isBlank()) {
                        return Mono.just(List.<CodeChunk>of());
                    }
                    return getEmbedding(query)
                            .flatMap(queryEmbedding -> {
                                Aggregation aggregation = Aggregation.newAggregation(
                                        Aggregation.stage(buildVectorSearchStage(
                                                embeddingIndexName,
                                                session.getProjectId(),
                                                embeddingModel,
                                                queryEmbedding)));
                                return mongoTemplate.aggregate(
                                                aggregation,
                                                ProjectEmbedding.COLLECTION,
                                                ProjectEmbedding.class)
                                        .take(TOP_K_CHUNKS)
                                        .collectList()
                                        .flatMap(hits -> expandContextWindows(
                                                session.getProjectId(),
                                                hits));
                            });
                });
    }
```
*   `findRelevantChunks(...)`: Retrieval stage of RAG.
*   Uses only the system OpenRouter embedding key and the same Nemotron model used while indexing; it never forwards any recruiter-configured chat credential. `$vectorSearch` performs cosine similarity in MongoDB and pre-filters on both `projectId` and `embeddingModel`, so vectors belonging to another project or an old model are never candidates. Each of the five highest-ranked hits is expanded to the same file's `[chunkIndex - 5, chunkIndex + 5]` range, clamped at zero. The neighbor query repeats the project/model scope, and overlapping ranges are deduplicated before the ordered source context reaches the candidate LLM.

---

## 4. `LlmModelFetchService.java`

Retrieves lists of available chat models directly from provider APIs.

```java
@Service
@Slf4j
public class LlmModelFetchService {
    private static final int MAX_MODEL_CATALOG_BYTES = 8 * 1024 * 1024;
    private final WebClient webClient;

    public LlmModelFetchService(WebClient.Builder webClientBuilder) {
        ExchangeStrategies strategies = ExchangeStrategies.builder()
                .codecs(codecs -> codecs.defaultCodecs()
                        .maxInMemorySize(MAX_MODEL_CATALOG_BYTES))
                .build();
        this.webClient = webClientBuilder.clone()
                .exchangeStrategies(strategies)
                .build();
    }

    public Mono<List<LlmModelDto>> fetchModels(String provider, String apiKey, String endpoint) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return Mono.error(new IllegalArgumentException("API Key is required to fetch models"));
        }

        return switch (provider.toLowerCase()) {
            case "openai" -> fetchOpenAiModels(apiKey, endpoint);
            case "openrouter" -> fetchOpenRouterModels(apiKey);
            case "anthropic" -> fetchAnthropicModels(apiKey);
            case "google", "gemini" -> fetchGeminiModels(apiKey);
            default -> Mono.error(new IllegalArgumentException("Unsupported provider: " + provider));
        };
    }
```
*   `fetchModels(...)`: Routes requests to the appropriate provider client based on the provider parameter.

```java
    private Mono<List<LlmModelDto>> fetchOpenRouterModels(String apiKey) {
        return webClient.get()
                .uri("https://openrouter.ai/api/v1/models?output_modalities=text")
                .header("Authorization", "Bearer " + apiKey)
                .header("X-OpenRouter-Title", "Mutex")
                .exchangeToMono(response -> {
                    if (response.statusCode().is2xxSuccessful()) {
                        return response.bodyToMono(Map.class);
                    }
                    int status = response.statusCode().value();
                    return response.releaseBody()
                            .then(Mono.error(openRouterStatusException(status)));
                })
                .map(this::parseOpenRouterModels);
    }
```
*   `fetchOpenRouterModels(...)`: Fetches the official text-model catalog. Parsing ignores malformed entries, sorts IDs, and derives a usable completion/context limit. The production chain retries one transient `WebClientRequestException`, then maps exhausted transport/decoding failures to a safe HTTP 502 `ApiException`.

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
*   `fetchOpenAiModels(...)`: Requests models from the OpenAI endpoint, filters chat identifiers (`gpt`, `o1`, `o3`), and supplies separate conservative input/output metadata because that endpoint does not publish limits.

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
                                int outputTokenLimit = 131072;
                                if (m.containsKey("outputTokenLimit")) {
                                    outputTokenLimit = (Integer) m.get("outputTokenLimit");
                                }
                                return new LlmModelDto(
                                        id,
                                        131072,
                                        outputTokenLimit);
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
    Flux<LlmMessageChunk> streamChat(List<Map<String, Object>> messages, String systemPrompt, String model, Double temperature, List<Map<String, Object>> tools, Integer maxOutputTokens);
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
        return switch (option.getProvider().trim().toUpperCase()) {
            case "OPENROUTER" -> new OpenRouterApi(option.getApiKey(), webClientBuilder);
            case "GEMINI", "GOOGLE" -> new GeminiApi(option.getApiKey(), webClientBuilder);
            case "CLAUDE", "ANTHROPIC" -> new ClaudeApi(option.getApiKey(), webClientBuilder);
            default -> new OpenAiApi(option.getApiKey(), webClientBuilder);
        };
    }
}
```
*   Dynamically instantiates provider clients based on the config.

### `OpenRouterApi.java`

`OpenRouterApi` is a named OpenAI-compatible adapter. It fixes the base URL to `https://openrouter.ai/api/v1`, adds the optional OpenRouter application-title header, and inherits the existing OpenAI-format SSE/tool-call behavior. Because it extends `OpenAiApi`, the agent loop maps MCP tools to the OpenAI tool schema for OpenRouter requests.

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

Implements the `LlmApi` interface to call OpenAI's streaming chat endpoint.

```java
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
```
* `OpenAiApi`: Class implementing `LlmApi` utilizing Lombok logging.
* `apiKey`, `baseUrl`, `webClient`: Internal configuration properties for accessing OpenAI.

```java
    public OpenAiApi(String apiKey, WebClient.Builder webClientBuilder) {
        this.apiKey = apiKey;
        this.baseUrl = "https://api.openai.com/v1";
        this.webClient = webClientBuilder
                .baseUrl(this.baseUrl)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + this.apiKey)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }
```
* `OpenAiApi(...)`: Constructor initializing base url, API key authorization header, and building the web client.

```java
    @Override
    @SuppressWarnings("unchecked")
    public Flux<LlmMessageChunk> streamChat(List<Map<String, Object>> messages, String systemPrompt, String model, Double temperature, List<Map<String, Object>> tools, Integer maxOutputTokens) {
        List<Map<String, Object>> finalMessages = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            finalMessages.add(Map.of("role", "system", "content", systemPrompt));
        }
        finalMessages.addAll(messages);
```
* `streamChat(...)`: Implements unified streaming chat flow.
* `finalMessages`: Buffer storing system rules as a virtual prefix message.
* `addAll(messages)`: Appends subsequent conversation logs.

```java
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
```
* `requestBody`: Builds the JSON completion payload.
* `stream`, `max_tokens`: Enforces server-sent events stream response and output token limit.
* `temperature` & `tools`: Optional elements populated only when provided.

```java
        StringBuilder toolCallId = new StringBuilder();
        StringBuilder toolCallName = new StringBuilder();
        StringBuilder toolCallArgs = new StringBuilder();
```
* `toolCallId`, `toolCallName`, `toolCallArgs`: Stateful builders that reconstruct chunked JSON tool invocations across individual SSE frames.

```java
        return webClient.post()
                .uri("/chat/completions")
                .bodyValue(requestBody)
                .retrieve()
                .bodyToFlux(String.class)
                .mapNotNull(LlmSsePayload::extract)
```
* `post().uri("/chat/completions")`: Dispatches POST request.
* `bodyToFlux(String.class)`: Receives streaming chunk strings.
* `LlmSsePayload.extract(...)`: Accepts an original SSE frame or WebClient-decoded event data, and ignores `[DONE]`/metadata-only events.

```java
                .mapNotNull(json -> {
                    try {
                        Map<String, Object> response = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Map.class);
                        List<Map<String, Object>> choices = (List<Map<String, Object>>) response.get("choices");
```
* `readValue(json, Map.class)`: Instantiates a map of properties from the raw line.
* `choices`: Extracts list of output completions.

```java
                        if (choices != null && !choices.isEmpty()) {
                            Map<String, Object> choice = choices.get(0);
                            Map<String, Object> delta = (Map<String, Object>) choice.get("delta");
                            LlmMessageChunk chunk = new LlmMessageChunk();
```
* `choice`: Inspects the primary completion option.
* `delta`: Retrieves incremental content properties.
* `LlmMessageChunk`: Instantiates a blank generic output envelope.

```java
                            if (delta != null) {
                                if (delta.containsKey("content") && delta.get("content") != null) {
                                    chunk.setContent((String) delta.get("content"));
                                    return chunk;
                                }
```
* `delta.containsKey("content")`: If regular chat text is present, sets content and emits the chunk immediately.

```java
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
```
* `delta.containsKey("tool_calls")`: Inspects if a tool signature is streaming.
* `append(...)`: Aggregates the tool's ID, function name, and serial arguments across multiple frames.

```java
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
```
* `finishReason`: Detects why the generation stopped. If `tool_calls` is returned, it means the tool call collection is complete. Emits the fully assembled `LlmMessageChunk`.
* `catch`: Suppresses parsing glitches on empty metadata frames, returning `null`.

```java
                .onErrorResume(e -> {
                    log.error("Error streaming OpenAI response: {}", e.getMessage());
                    LlmMessageChunk errChunk = new LlmMessageChunk();
                    errChunk.setContent("Error getting AI response: " + e.getMessage());
                    return Flux.just(errChunk);
                });
    }
}
```
* `onErrorResume(...)`: Logs errors and yields a user-facing error message chunk in the stream.


### `ClaudeApi.java`

Implements the `LlmApi` interface for Anthropic Claude's message streaming format.

```java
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
```
* `ClaudeApi`: Anthropic Claude API model integrator.
* `apiKey`, `baseUrl`, `webClient`: Internal configuration and networking components.

```java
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
```
* `ClaudeApi(...)`: Constructor mapping x-api-key, required API version header, and building the web client.

```java
    @Override
    @SuppressWarnings("unchecked")
    public Flux<LlmMessageChunk> streamChat(List<Map<String, Object>> messages, String systemPrompt, String model, Double temperature, List<Map<String, Object>> tools, Integer maxOutputTokens) {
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
```
* `streamChat(...)`: Invokes the Anthropic API.
* `model`: Resolves to sonnet-3.5 by default.
* `system`: Passed as a dedicated attribute rather than a message role.

```java
        StringBuilder toolCallId = new StringBuilder();
        StringBuilder toolCallName = new StringBuilder();
        StringBuilder toolCallArgs = new StringBuilder();
```
* `toolCallId`, `toolCallName`, `toolCallArgs`: Buffers to capture tool attributes from stream blocks.

```java
        return webClient.post()
                .uri("/messages")
                .bodyValue(requestBody)
                .retrieve()
                .bodyToFlux(String.class)
                .mapNotNull(LlmSsePayload::extract)
```
* `post().uri("/messages")`: Dispatches POST request.
* `LlmSsePayload.extract(...)`: Normalizes raw and already-decoded Anthropic SSE data.

```java
                .mapNotNull(json -> {
                    try {
                        Map<String, Object> response = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Map.class);
                        String type = (String) response.get("type");
                        LlmMessageChunk chunk = new LlmMessageChunk();
```
* `type`: Inspects the event message type.
* `LlmMessageChunk`: Instantiates output chunk envelope.

```java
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
```
* `content_block_delta`: Receives text or tool arguments chunk.
* `text_delta`: Emits standard text token.
* `input_json_delta`: Accumulates streaming arguments JSON.

```java
                        } else if ("content_block_start".equals(type)) {
                            Map<String, Object> contentBlock = (Map<String, Object>) response.get("content_block");
                            if (contentBlock != null && "tool_use".equals(contentBlock.get("type"))) {
                                toolCallId.append((String) contentBlock.get("id"));
                                toolCallName.append((String) contentBlock.get("name"));
                            }
```
* `content_block_start`: Start of a block. Captures the tool's ID and name.

```java
                        } else if ("content_block_stop".equals(type)) {
                            if (toolCallName.length() > 0) {
                                chunk.setToolCallId(toolCallId.toString());
                                chunk.setToolCallName(toolCallName.toString());
                                chunk.setToolCallArgs(toolCallArgs.toString());
                                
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
```
* `content_block_stop`: Triggers when a block finishes. If a tool was being accumulated, maps builders, clears buffers for the next block, and returns the chunk.

```java
                .onErrorResume(e -> {
                    log.error("Error streaming Claude response: {}", e.getMessage());
                    LlmMessageChunk errChunk = new LlmMessageChunk();
                    errChunk.setContent("Error getting AI response: " + e.getMessage());
                    return Flux.just(errChunk);
                });
    }
}
```
* `onErrorResume(...)`: Catch errors and return error details.


### `GeminiApi.java`

Implements the `LlmApi` interface to route and parse Google Gemini stream contents.

```java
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
```
* `GeminiApi`: Google Gemini model client.

```java
    public GeminiApi(String apiKey, WebClient.Builder webClientBuilder) {
        this.apiKey = apiKey;
        this.baseUrl = "https://generativelanguage.googleapis.com/v1beta";
        this.webClient = webClientBuilder
                .baseUrl(this.baseUrl)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }
```
* `GeminiApi(...)`: Constructor specifying base URL and setting JSON Content-Type.

```java
    @Override
    @SuppressWarnings("unchecked")
    public Flux<LlmMessageChunk> streamChat(List<Map<String, Object>> messages, String systemPrompt, String model, Double temperature, List<Map<String, Object>> tools, Integer maxOutputTokens) {
        Map<String, Object> requestBody = new HashMap<>();

        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            Map<String, Object> systemInstruction = new HashMap<>();
            Map<String, Object> parts = new HashMap<>();
            parts.put("text", systemPrompt);
            systemInstruction.put("parts", parts);
            requestBody.put("systemInstruction", systemInstruction);
        }
```
* `systemInstruction`: Maps the system prompt to Gemini's expected instruction schema.

```java
        List<Map<String, Object>> geminiMessages = new ArrayList<>();
        for (Map<String, Object> msg : messages) {
            Map<String, Object> parts = new HashMap<>();
            if (msg.containsKey("content")) {
                parts.put("text", msg.get("content"));
            }
            Map<String, Object> geminiMsg = new HashMap<>();
            String role = "user".equals(msg.get("role")) ? "user" : "model";
            geminiMsg.put("role", role);
            geminiMsg.put("parts", List.of(parts));
            geminiMessages.add(geminiMsg);
        }
        requestBody.put("contents", geminiMessages);
```
* `contents`: Maps roles from "user" to "user", and "assistant" to "model", passing them under a "parts" array.

```java
        if (temperature != null) {
            Map<String, Object> generationConfig = new HashMap<>();
            generationConfig.put("temperature", temperature);
            requestBody.put("generationConfig", generationConfig);
        }
        if (tools != null && !tools.isEmpty()) {
            requestBody.put("tools", tools);
        }
```
* `generationConfig`: Encompasses constraints like temperature.
* `tools`: Supplies tool definitions to the API.

```java
        String finalModel = model != null ? model : "gemini-1.5-pro-latest";
        String uri = "/models/" + finalModel + ":streamGenerateContent?key=" + apiKey;
```
* `uri`: Gemini appends the API key as a query parameter rather than an Authorization header.

```java
        return webClient.post()
                .uri(uri)
                .bodyValue(requestBody)
                .retrieve()
                .bodyToFlux(String.class)
                .mapNotNull(LlmSsePayload::extract)
```
* `post().uri(uri)`: Submits POST request.
* `LlmSsePayload.extract(...)`: Normalizes raw and already-decoded Gemini SSE data.

```java
                .mapNotNull(json -> {
                    try {
                        Map<String, Object> response = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Map.class);
                        List<Map<String, Object>> candidates = (List<Map<String, Object>>) response.get("candidates");
```
* `candidates`: Extracts output candidates list.

```java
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
```
* `part.containsKey("text")`: Emits standard text chunk if present.
* `part.containsKey("functionCall")`: Reconstructs tool calls. Emits name and serialized arguments object in a single chunk.

```java
                .onErrorResume(e -> {
                    log.error("Error streaming Gemini response: {}", e.getMessage());
                    LlmMessageChunk errChunk = new LlmMessageChunk();
                    errChunk.setContent("Error getting AI response: " + e.getMessage());
                    return Flux.just(errChunk);
                });
    }
}
```
* `onErrorResume(...)`: Catch errors and return error details.


### `McpClient.java`

Handles lifecycle and communication with Model Context Protocol (MCP) servers using standard input/output.

```java
package com.mutex.ai.service.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import reactor.core.publisher.Mono;
import java.io.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
public class McpClient implements AutoCloseable {
    private final ObjectMapper objectMapper;
    private final String command;
    private final List<String> args;
    private final Map<String, String> env;

    private Process process;
    private BufferedReader in;
    private BufferedWriter out;
    private final AtomicInteger messageId = new AtomicInteger(1);
    private final Map<Integer, MonoSinkWithTimeout> pendingRequests = new ConcurrentHashMap<>();
```
* `McpClient`: Exposes local subprocess tool calling mapping.
* `messageId`: Incremental unique identifier for JSON-RPC requests.
* `pendingRequests`: Registry linking message IDs to reactive `MonoSink` listeners.

```java
    private static class MonoSinkWithTimeout {
        public final reactor.core.publisher.MonoSink<Map<String, Object>> sink;
        public MonoSinkWithTimeout(reactor.core.publisher.MonoSink<Map<String, Object>> sink) {
            this.sink = sink;
        }
    }
```
* `MonoSinkWithTimeout`: Holder class enclosing the reactive pipeline sink.

```java
    public McpClient(ObjectMapper objectMapper, String command, List<String> args, Map<String, String> env) {
        this.objectMapper = objectMapper;
        this.command = command;
        this.args = args != null ? args : new ArrayList<>();
        this.env = env != null ? env : new HashMap<>();
    }
```
* `McpClient(...)`: Constructor caching command binaries, parameters, and environment overrides.

```java
    public Mono<Void> initialize() {
        return Mono.fromCallable(() -> {
            List<String> commandLine = new ArrayList<>();
            commandLine.add(command);
            commandLine.addAll(args);

            ProcessBuilder pb = new ProcessBuilder(commandLine);
            if (env != null && !env.isEmpty()) {
                pb.environment().putAll(env);
            }
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
            
            this.process = pb.start();
            this.in = new BufferedReader(new InputStreamReader(process.getInputStream(), java.nio.charset.StandardCharsets.UTF_8));
            this.out = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), java.nio.charset.StandardCharsets.UTF_8));

            Thread readerThread = new Thread(this::readLoop);
            readerThread.setDaemon(true);
            readerThread.start();
            return null;
        }).then(sendInitializeRequest());
    }
```
* `initialize()`: Starts the child process, maps stdin/stdout streams, kicks off the asynchronous line reader thread, and executes the initialize handshake.

```java
    private void readLoop() {
        try {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                try {
                    Map<String, Object> response = objectMapper.readValue(line, new TypeReference<>() {});
                    if (response.containsKey("id")) {
                        Object idObj = response.get("id");
                        if (idObj instanceof Integer || idObj instanceof String) {
                            int id = idObj instanceof Integer ? (Integer) idObj : Integer.parseInt((String) idObj);
                            MonoSinkWithTimeout pending = pendingRequests.remove(id);
                            if (pending != null) {
                                pending.sink.success(response);
                            }
                        }
                    }
                } catch (Exception e) {
                    log.warn("Failed to parse MCP response: {}", line, e);
                }
            }
        } catch (IOException e) {
            log.error("MCP reader thread stopped", e);
        }
    }
```
* `readLoop()`: Loops reading output lines from the subprocess. Matches incoming message IDs against the request map, and triggers success on the matching reactive sink.

```java
    private Mono<Map<String, Object>> sendRequest(String method, Map<String, Object> params) {
        return Mono.<Map<String, Object>>create(sink -> {
            int id = messageId.getAndIncrement();
            pendingRequests.put(id, new MonoSinkWithTimeout(sink));
            
            Map<String, Object> request = new HashMap<>();
            request.put("jsonrpc", "2.0");
            request.put("id", id);
            request.put("method", method);
            if (params != null) request.put("params", params);

            try {
                String json = objectMapper.writeValueAsString(request);
                out.write(json + "\n");
                out.flush();
            } catch (IOException e) {
                pendingRequests.remove(id);
                sink.error(e);
            }
        }).timeout(java.time.Duration.ofSeconds(30));
    }
```
* `sendRequest(...)`: Serializes a JSON-RPC request and writes it to the subprocess input stream, enforcing a 30-second response timeout.

```java
    private Mono<Void> sendInitializeRequest() {
        Map<String, Object> params = new HashMap<>();
        params.put("protocolVersion", "2024-11-05");
        params.put("capabilities", new HashMap<>());
        params.put("clientInfo", Map.of("name", "mutex-backend", "version", "1.0.0"));

        return sendRequest("initialize", params)
                .then(sendNotification("notifications/initialized", null));
    }
```
* `sendInitializeRequest()`: Performs the MCP handshake. `initialize` is a request with an ID; `notifications/initialized` is correctly emitted as a notification without waiting for a response.

```java
    public Mono<List<Map<String, Object>>> listTools() {
        return sendRequest("tools/list", new HashMap<>())
                .map(response -> {
                    if (response.containsKey("result")) {
                        Map<String, Object> result = (Map<String, Object>) response.get("result");
                        if (result.containsKey("tools")) {
                            return (List<Map<String, Object>>) result.get("tools");
                        }
                    }
                    return new ArrayList<>();
                });
    }
```
* `listTools()`: Queries the MCP server for its list of available tools.

```java
    public Mono<Map<String, Object>> callTool(String name, Map<String, Object> arguments) {
        Map<String, Object> params = new HashMap<>();
        params.put("name", name);
        params.put("arguments", arguments != null ? arguments : new HashMap<>());

        return sendRequest("tools/call", params)
                .map(response -> {
                    if (response.containsKey("result")) {
                        return (Map<String, Object>) response.get("result");
                    }
                    if (response.containsKey("error")) {
                        throw new RuntimeException("MCP Tool Error: " + response.get("error"));
                    }
                    return new HashMap<>();
                });
    }
```
* `callTool(...)`: Invokes a specific tool on the MCP server with arguments.

```java
    @Override
    public void close() {
        if (process != null && process.isAlive()) {
            process.destroy();
        }
    }
}
```
* `close()`: Cleans up resources by terminating the child process.


### `McpToolMapper.java`

Maps generic Model Context Protocol tool schemas to specific provider schemas.

```java
package com.mutex.ai.service.mcp;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class McpToolMapper {
```
* `McpToolMapper`: Utility class to format schema specifications.

```java
    public static List<Map<String, Object>> toOpenAiTools(List<Map<String, Object>> mcpTools) {
        List<Map<String, Object>> openAiTools = new ArrayList<>();
        if (mcpTools == null) return openAiTools;

        for (Map<String, Object> tool : mcpTools) {
            Map<String, Object> function = new HashMap<>();
            function.put("name", tool.get("name"));
            function.put("description", tool.get("description"));
            function.put("parameters", tool.get("inputSchema"));

            Map<String, Object> openAiTool = new HashMap<>();
            openAiTool.put("type", "function");
            openAiTool.put("function", function);

            openAiTools.add(openAiTool);
        }
        return openAiTools;
    }
```
* `toOpenAiTools(...)`: Maps MCP definitions into OpenAI-compliant `type: "function"` objects, translating the `inputSchema` to `parameters`.

```java
    public static List<Map<String, Object>> toClaudeTools(List<Map<String, Object>> mcpTools) {
        List<Map<String, Object>> claudeTools = new ArrayList<>();
        if (mcpTools == null) return claudeTools;

        for (Map<String, Object> tool : mcpTools) {
            Map<String, Object> claudeTool = new HashMap<>();
            claudeTool.put("name", tool.get("name"));
            claudeTool.put("description", tool.get("description"));
            claudeTool.put("input_schema", tool.get("inputSchema"));

            claudeTools.add(claudeTool);
        }
        return claudeTools;
    }
```
* `toClaudeTools(...)`: Maps MCP tools to Claude's format, translating `inputSchema` to `input_schema`.

```java
    public static List<Map<String, Object>> toGeminiTools(List<Map<String, Object>> mcpTools) {
        List<Map<String, Object>> functionDeclarations = new ArrayList<>();
        if (mcpTools == null) return new ArrayList<>();

        for (Map<String, Object> tool : mcpTools) {
            Map<String, Object> function = new HashMap<>();
            function.put("name", tool.get("name"));
            function.put("description", tool.get("description"));
            function.put("parameters", tool.get("inputSchema"));
            functionDeclarations.add(function);
        }

        Map<String, Object> geminiTool = new HashMap<>();
        geminiTool.put("functionDeclarations", functionDeclarations);
        return List.of(geminiTool);
    }
}
```
* `toGeminiTools(...)`: Maps MCP tools to Gemini's format by packing them under a `functionDeclarations` key.

---

## 6. Models and DTOs

*   **`ChatSession.java`**: MongoDB entity. Fields: `id`, `projectSessionId`, `candidateEmail`, `title`, `llmOptionId`, `createdAt`, `updatedAt`, and `messages` (List of `ChatMessage`).
*   **`ChatMessage.java`**: Represents a single message bubble. Fields: `role` (system/user/assistant/tool), `content`, `toolCallId`, `name`, `timestamp`.
*   **`ProjectEmbedding.java`**: Durable MongoDB entity stored in `project_embeddings`. Fields: `projectId`, `fileName`, `filePath`, `chunkIndex`, `content`, `embeddingModel`, `fileEmbedding`, and `createdAt`. Normal compound indexes support project cleanup/readiness, while `project_embedding_vector_index` performs project-filtered semantic retrieval.
*   **`CodeChunk.java`**: Internal prompt-context projection produced from a `ProjectEmbedding`; it is not persisted.
*   **`ChatRequest.java`**: Fields: `message` (required), `currentFilePath`, `llmOptionId` (required selection ID).
*   **`FetchModelsRequest.java`**: Request DTO to query models. Fields: `provider`, `apiKey`, `endpoint`.
*   **`LlmModelDto.java`**: Response containing model details. Fields: `id`, `inputTokenLimit`, `outputTokenLimit`.
## Chat pagination

AI thread directories use Mongo-backed `PageResponse<ChatSessionSummary>`.
Thread detail/history returns a `ChatSessionPage` whose nested message page is
newest-page first but chronologically ordered inside the page for display.
Candidates request older pages explicitly. Persisted session messages remain
hard-bounded by the AI context retention limit.
