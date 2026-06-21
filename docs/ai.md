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

## Dynamic LLM Configuration
*   **Feature**: Recruiters can define custom LLM options (Provider, Model, API Key, System Prompt, Tools, Skill Zip) for their projects.
*   **LlmOption**: A new nested document LlmOption in the Project model stores these configs.
*   **Factory Pattern**: LlmApiFactory dynamically creates instances of OpenAiApi, GeminiApi, or ClaudeApi based on the candidate's chosen LlmOptionId.
*   **Candidate Access**: The LlmOptionPublic projection ensures candidates only see safe parameters (id, provider, model) and not the API key or system prompts.
# #   5 .   M o d e l   C o n t e x t   P r o t o c o l   ( M C P )   a n d   S k i l l s 
 
 # # #   M c p C l i e n t . j a v a 
 E x e c u t e s   e x t e r n a l   M C P   t o o l s   o v e r   s t d i o . 
 *       * * I n i t i a l i z a t i o n * * :   U s e s   P r o c e s s B u i l d e r   t o   s t a r t   a   s u b p r o c e s s   ( e . g .   
 p x   . . . )   p r o v i d e d   b y   t h e   r e c r u i t e r ' s   m c p C o n f i g .   C o m m u n i c a t e s   u s i n g   s t a n d a r d   i n p u t / o u t p u t   o v e r   J S O N - R P C . 
 *       * * M e s s a g e   L o o p * * :   A   d e d i c a t e d   t h r e a d   r e a d s   s t d o u t   a n d   p a r s e s   i n c o m i n g   j s o n r p c   m e s s a g e s   ( r e s p o n s e s   o r   n o t i f i c a t i o n s ) . 
 *       * * l i s t T o o l s ( ) * * :   S e n d s   a   	 o o l s / l i s t   R P C   c a l l   t o   r e t r i e v e   a v a i l a b l e   t o o l s   f r o m   t h e   e x t e r n a l   s e r v e r . 
 *       * * c a l l T o o l ( n a m e ,   a r g s ) * * :   S e n d s   a   	 o o l s / c a l l   R P C   c a l l   a n d   r e t u r n s   t h e   t o o l   e x e c u t i o n   r e s u l t . 
 
 # # #   M c p T o o l M a p p e r . j a v a 
 C o n v e r t s   M C P   T o o l   s c h e m a s   i n t o   p r o v i d e r - s p e c i f i c   s c h e m a s . 
 *       	 o O p e n A i T o o l s ( ) :   M a p s   M C P   p a r a m e t e r s   t o   O p e n A I ' s   f u n c t i o n   c a l l i n g   { " t y p e " :   " f u n c t i o n " ,   " f u n c t i o n " :   { " n a m e " :   . . . ,   " p a r a m e t e r s " :   . . . } } . 
 *       	 o G e m i n i T o o l s ( )   /   	 o C l a u d e T o o l s ( ) :   A d a p t   t h e   J S O N   S c h e m a   f o r m a t   t o   m a t c h   G o o g l e   a n d   A n t h r o p i c   A P I   r e q u i r e m e n t s . 
 
 # # #   L l m A p i F a c t o r y . j a v a 
 D y n a m i c a l l y   i n s t a n t i a t e s   t h e   c o r r e c t   L l m A p i   i n t e r f a c e   i m p l e m e n t a t i o n   b a s e d   o n   t h e   L l m O p t i o n   c h o s e n   b y   t h e   u s e r . 
 *       c r e a t e C l i e n t ( ) :   L o o k s   a t   p r o v i d e r   ( O P E N A I ,   G E M I N I ,   C L A U D E )   a n d   i n j e c t s   t h e   d y n a m i c    a s e U r l   a n d    p i K e y . 
 *       R e t u r n s   i m p l e m e n t a t i o n s   o f   O p e n A i A p i ,   G e m i n i A p i ,   o r   C l a u d e A p i   w h i c h   a l l   r e t u r n   a   r e a c t i v e   F l u x < L l m M e s s a g e C h u n k > . 
 
 # # #   S k i l l s   P r o c e s s i n g   ( A i C h a t S e r v i c e . j a v a ) 
 *        e t c h A n d P a r s e S k i l l Z i p ( ) :   D o w n l o a d s   a   . z i p   f i l e   f r o m   L o c a l S t o r a g e S e r v i c e   s p e c i f i e d   b y   t h e   r e c r u i t e r .   U n z i p s   i t   i n   m e m o r y   a n d   r e a d s   a l l   . m d ,   . t x t ,   a n d   . m d c   f i l e s . 
 *       I n j e c t s   t h e s e   e x t r a c t e d   r u l e   s e t s   i n t o   t h e   s y s t e m P r o m p t . 
 
 # # #   A g e n t i c   L o o p   ( A i C h a t S e r v i c e . j a v a ) 
 *        u n A g e n t i c L o o p ( ) :   A   r e c u r s i v e   l o o p   h a n d l i n g   t o o l   c a l l s . 
 *       1 .   S u b m i t s   m e s s a g e s   t o   l l m A p i . s t r e a m C h a t ( ) . 
 *       2 .   C o l l e c t s   t h e   s t r e a m e d   c h u n k s .   I f   i t   d e t e c t s   i s T o o l C a l l ( )   = =   t r u e ,   i t   c r e a t e s   a n    s s i s t a n t   t o o l - c a l l   m e s s a g e . 
 *       3 .   D i s p a t c h e s   t h e   t o o l   e x e c u t i o n   t o   m c p C l i e n t . c a l l T o o l ( ) . 
 *       4 .   A p p e n d s   t h e   t o o l   r e s u l t   a s   a   	 o o l   m e s s a g e   a n d   r e c u r s i v e l y   c a l l s    u n A g e n t i c L o o p ( ) . 
 *       5 .   R e t u r n s   t h e   f i n a l   g e n e r a t e d   t e x t   b a c k   t o   t h e   f r o n t e n d .  
 
 # # #   S e c u r i t y   a n d   S c a l a b i l i t y   G u a r d r a i l s 
 *       * * C o m m a n d   W h i t e l i s t i n g * * :   T h e   i n i t i a l i z e M c p C l i e n t   m e t h o d   e n f o r c e s   a   s t r i c t   A L L O W E D _ M C P _ C O M M A N D S   l i s t   ( e . g . ,   
 o d e ,   
 p x ,   p y t h o n )   t o   p r e v e n t   a r b i t r a r y   O S   c o m m a n d   e x e c u t i o n   ( R C E )   v i a   m a l i c i o u s   m c p C o n f i g   t r a n s p o r t   s e t u p s . 
 *       * * T o o l   E x e c u t i o n   D e p t h   L i m i t * * :   T h e    u n A g e n t i c L o o p   m a i n t a i n s   a   s t r i c t   d e p t h   c o u n t e r   t h a t   t e r m i n a t e s   t h e   r e c u r s i v e   c h a i n   a t   a   d e p t h   o f   5   i t e r a t i o n s .   T h i s   p r o t e c t s   t h e   b a c k e n d   f r o m   i n f i n i t e   r e c u r s i v e   l o o p s   a n d   m e m o r y   e x h a u s t i o n   ( S t a c k O v e r f l o w / O O M )   i n   c a s e   t h e   L L M   e n t e r s   a n   u n r e c o v e r a b l e   t o o l - e r r o r   l o o p .  
 