# Java-Level Module Deep Dive: `ai`

This document provides the exact line-by-line, code-block style explanation of the **AI** module. This module provides a built-in "Copilot" for the candidate. It handles SSE (Server-Sent Events) streaming for real-time ChatGPT-like responses, and uses Vector Embeddings backed by Redis for Retrieval-Augmented Generation (RAG) against the candidate's custom workspace code.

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
*   `sendMessage()`: The primary chat endpoint.
*   `produces = MediaType.TEXT_EVENT_STREAM_VALUE`: **Crucial.** This tells Spring WebFlux not to wait for the entire AI response to generate. Instead, it holds the HTTP connection open and streams text chunks (`Flux<String>`) back to the browser exactly as OpenAI generates them, creating the "typing" effect.

```java
    @GetMapping("/{projectId}/history")
    public Mono<ApiResponse<ChatSession>> getChatHistory(...) {
        return aiChatService.getHistory(projectId, authentication.getName()).map(ApiResponse::success);
    }

    @DeleteMapping("/{projectId}/history")
    public Mono<ApiResponse<Void>> clearHistory(...) {
        return aiChatService.clearHistory(projectId, authentication.getName()).thenReturn(ApiResponse.successMessage("Chat history cleared"));
    }
```
*   Standard CRUD endpoints to retrieve and wipe the candidate's chat history for a specific interview session.

```java
    @PostMapping("/{projectId}/index")
    public Mono<ApiResponse<Void>> indexProject(...) {
        return codeIndexingService.indexProject(projectId).thenReturn(ApiResponse.successMessage("Project indexing started"));
    }
}
```
*   `indexProject()`: An endpoint to manually trigger a re-index of the candidate's code into the Vector Database (Redis).

---

## 2. `AiChatService.java`

Handles the business logic of constructing prompts, fetching context, and communicating with the OpenAI LLM.

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class AiChatService {
    private static final int MAX_HISTORY = 10;
    private static final int MAX_SMALL_PROJECT_BYTES = 50 * 1024; // 50KB limit for full-context stuffing
    private final ChatSessionRepository chatSessionRepository;
    private final ProjectSessionRepository projectSessionRepository;
    private final CodeIndexingService codeIndexingService;
```

```java
    public Flux<String> sendMessage(String projectId, String userId, ChatRequest request) {
        return projectSessionRepository.findById(projectId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")))
                .flatMapMany(project -> {
                    long totalBytes = 0; // TODO: Fetch dynamically

                    Mono<String> contextMono;
                    if (totalBytes <= MAX_SMALL_PROJECT_BYTES) {
                        contextMono = Mono.just(buildSmallProjectContext(project, request.currentFilePath()));
                    } else {
                        contextMono = codeIndexingService.findRelevantChunks(projectId, request.message())
                                .map(chunks -> buildLargeProjectContext(project, request.currentFilePath(), chunks));
                    }
```
*   `sendMessage()`: Determines the Context Strategy.
*   If the project is under 50KB, it just dumps *all* the files directly into the prompt (`buildSmallProjectContext`).
*   If it's large, it asks the `CodeIndexingService` to do a semantic search (`findRelevantChunks`) based on the user's message to find only the relevant pieces of code.

```java
                    return contextMono.flatMapMany(context ->
                            getOrCreateSession(projectId, userId)
                                    .flatMapMany(session -> {
                                        String systemPrompt = buildSystemPrompt(project, context);
                                        List<Map<String, String>> messages = buildMessages(session, systemPrompt, request.message());
                                        String model = request.model() != null ? request.model() : defaultModel;

                                        return streamCompletion(messages, model)
```
*   Builds the `systemPrompt` (injecting the code context) and appends the conversational history (`buildMessages`).
*   Calls `streamCompletion()` to hit the OpenAI API.

```java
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
```
*   Because `streamCompletion` returns a `Flux<String>`, this block intercepts the stream.
*   `.doOnComplete()`: Saves the user's original message to the DB.
*   `.collectList()`: Gathers all the tiny streaming chunks (like "The", " function", " is") into a single list.
*   `.flatMapMany(...)`: Joins the chunks together, saves the massive full response to MongoDB as the `assistant` message, and then re-emits the chunks back down the chain so the frontend still gets the streaming effect.

```java
    private String buildSystemPrompt(ProjectSession project, String context) {
        return "You are an AI coding assistant for the Mutex platform. " +
                "You are helping a developer work on the project: \"" + project.getName() + "\".\n\n" +
                "The project uses Dockerfile: " + project.getDockerFilePath() + "\n\n" +
                context + "\n\n" +
                "Guidelines:\n" +
                "- Provide concise, accurate code suggestions\n" +
                "- Reference specific files and line numbers when possible\n" +
                "- Format code blocks with appropriate language tags";
    }
```
*   `buildSystemPrompt()`: The master instruction set for the LLM.

```java
    @SuppressWarnings("unchecked")
    private Flux<String> streamCompletion(List<Map<String, String>> messages, String model) {
        // ... builds WebClient request to OpenAI ...
        return client.post()
                .uri("/chat/completions")
                .bodyValue(requestBody)
                .retrieve()
                .bodyToFlux(String.class)
```
*   Makes a non-blocking `POST` request to OpenAI with `stream: true`.

```java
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
                    } catch (Exception e) { return ""; }
                })
```
*   OpenAI streams responses using the SSE protocol, which prepends `data: ` to every JSON payload.
*   This code strips `data: `, parses the JSON, extracts the deeply nested `choices[0].delta.content` field, and yields just that raw string.

---

## 3. `CodeIndexingService.java`

Handles chunking code and generating Vector Embeddings to perform semantic RAG searches.

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class CodeIndexingService {
    private static final int CHUNK_SIZE_CHARS = 2048;
    private static final int TOP_K_CHUNKS = 5;
    private final ReactiveRedisTemplate<String, Object> redisTemplate;
```
*   Constants define that files should be split into 2048-character blocks, and searches should return the top 5 most relevant blocks.
*   Uses `ReactiveRedisTemplate` as a lightweight, fast Vector Database.

```java
    private Flux<Void> indexFile(String projectId, ProjectFile file) {
        List<String> chunks = chunkContent(file.getContent());
        return Flux.range(0, chunks.size())
                .flatMap(i -> {
                    String chunk = chunks.get(i);
                    return getEmbedding(chunk)
                            .flatMap(embedding -> {
                                CodeChunk codeChunk = CodeChunk.builder()
                                        .filePath(file.getPath())
                                        .chunkIndex(i)
                                        .content(chunk)
                                        .embedding(embedding)
                                        .build();
                                String key = "embedding:" + projectId + ":" + file.getPath() + ":" + i;
                                // ... saves JSON to Redis with 24hr TTL ...
                            });
                });
    }
```
*   `indexFile()`: Takes a file, splits it into chunks, asks OpenAI for the mathematical vector representation (`getEmbedding()`), and saves the result into Redis with a key format like `embedding:{projectId}:{path}:{index}`.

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
*   `chunkContent()`: A basic substring-based text splitter.

```java
    private Mono<List<Double>> getEmbedding(String text) {
        // ... makes API call to text-embedding-3-small ...
        return client.post()
                .uri("/embeddings")
                .bodyValue(requestBody)
                .retrieve()
                .bodyToMono(Map.class)
                .map(response -> {
                    List<Map<String, Object>> data = (List<Map<String, Object>>) response.get("data");
                    return (List<Double>) data.get(0).get("embedding"); // Returns an array of floats
                })
    }
```
*   `getEmbedding()`: Hits OpenAI's `v1/embeddings` endpoint. It returns an array of floating-point numbers (e.g., `[0.001, -0.042, 0.993...]`) that represent the semantic "meaning" of the code snippet.

```java
    public Mono<List<CodeChunk>> findRelevantChunks(String projectId, String query) {
        return getEmbedding(query)
                .flatMap(queryEmbedding -> {
                    String pattern = "embedding:" + projectId + ":*";
                    return redisTemplate.keys(pattern)
                            .flatMap(key -> redisTemplate.opsForValue().get(key))
                            .flatMap(obj -> { ... convert to CodeChunk ... })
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
    }
```
*   `findRelevantChunks()`: The RAG engine.
    1.  Converts the user's question (e.g., "Where is the login logic?") into a Vector.
    2.  Pulls *all* indexed code chunks for this project out of Redis.
    3.  Runs a mathematically intensive `cosineSimilarity` comparison between the question vector and every code chunk vector.
    4.  Sorts them descending by similarity score.
    5.  Returns the top 5 matches.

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
*   `cosineSimilarity()`: The standard mathematical formula for calculating the distance/angle between two n-dimensional vectors. A score of 1.0 means identical meaning, 0.0 means unrelated.

---

## 4. DTOs and Models

### Models
*   **`ChatSession.java`**: MongoDB entity. Fields: `id`, `projectId`, `userId`, `createdAt`, `updatedAt`, `messages` (List of `ChatMessage`).
*   **`ChatMessage.java`**: Represents a single bubble. Fields: `role` (user/assistant/system), `content`, `timestamp`.
*   **`CodeChunk.java`**: Redis entity used for RAG. Fields: `filePath`, `chunkIndex`, `content`, `embedding` (`List<Double>`).

### DTOs
*   **`ChatRequest.java`**: Contains `message`, `currentFilePath`, `model`.
*   **`ChatResponse.java`**: Not heavily used due to SSE streaming, but available as a fallback.
