# Java-Level Module Deep Dive: `ai`

The **AI** module is responsible for providing intelligent assistance to candidates during an assessment. It uses OpenAI to act as an interviewer or copilot. Crucially, it employs **Retrieval-Augmented Generation (RAG)** using Vector Embeddings to ensure the AI actually understands the candidate's custom codebase.

---

## 1. `AiInterviewService.java` (The AI Copilot)

This service manages the conversational logic. When a candidate asks a question, this service intercepts it, fetches relevant codebase context, and streams the AI's response back via Server-Sent Events (SSE).

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class AiInterviewService {
    private final CodeIndexingService codeIndexingService;
    private final ProjectSessionRepository projectSessionRepository;
```
*   `CodeIndexingService`: Responsible for searching the Redis database for relevant code snippets.
*   `ProjectSessionRepository`: Needed to verify the user's project ID.

```java
    @Value("${ai.openai.api-key:}")
    private String openAiApiKey;

    @Value("${ai.openai.base-url:https://api.openai.com/v1}")
    private String openAiBaseUrl;

    @Value("${ai.openai.model:gpt-4o-mini}")
    private String openAiModel;
```
*   Configures OpenAI credentials from the `application.yml` file. Notice it defaults to `gpt-4o-mini` for speed and cost-efficiency.

### Processing the Chat Request

```java
    public Flux<String> processChatMessage(String projectId, String message, String role) {
        return projectSessionRepository.findById(projectId)
                .flatMapMany(project -> {
                    // ... API Key Check ...

                    return codeIndexingService.findRelevantChunks(projectId, message)
                            .flatMapMany(chunks -> streamOpenAiResponse(project, message, chunks, role));
                });
    }
```
*   When a message arrives, we first use `findRelevantChunks(projectId, message)`. If the user asks "Where is the auth logic?", this service translates that question into a mathematical vector, compares it against the entire codebase in Redis, and returns the top 5 most relevant Java files (chunks).
*   It then passes those chunks to `streamOpenAiResponse` to build the prompt.

### Building the Prompt & Streaming

```java
    private Flux<String> streamOpenAiResponse(ProjectSession project, String userMessage, List<CodeChunk> contextChunks, String role) {
        StringBuilder systemPrompt = new StringBuilder();
        if ("RECRUITER".equals(role)) {
            systemPrompt.append("You are an AI assistant helping a recruiter review a candidate's code. ");
        } else {
            systemPrompt.append("You are an AI interviewer evaluating a candidate. Be helpful but do not give away direct answers. ");
        }
```
*   **Role-Based Behavior**: The AI behaves differently depending on who is asking. It helps recruiters review code, but it acts as a strict, non-spoon-feeding interviewer for candidates.

```java
        if (!contextChunks.isEmpty()) {
            systemPrompt.append("Here is the relevant code from the candidate's current workspace:\n");
            for (CodeChunk chunk : contextChunks) {
                systemPrompt.append("--- File: ").append(chunk.getFilePath()).append(" ---\n")
                        .append(chunk.getContent()).append("\n\n");
            }
        }
```
*   **The RAG Injection**: We inject the raw code snippets found by Redis directly into the hidden `system` prompt of the LLM. Now, when the AI answers the candidate's question, it has full, real-time context of their specific files.

```java
        WebClient client = WebClient.builder()
                .baseUrl(openAiBaseUrl)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + openAiApiKey)
                .build();
                // ... setup JSON request body with stream=true ...
```
*   We use Spring's `WebClient` to make a POST request to OpenAI. By setting `"stream": true` in the JSON body, OpenAI will return the response one word at a time, exactly like ChatGPT.

```java
        return client.post()
                .uri("/chat/completions")
                .bodyValue(requestBody)
                .retrieve()
                .bodyToFlux(String.class)
                .map(this::extractContentFromSse)
                .filter(s -> !s.isEmpty());
    }
```
*   `bodyToFlux(String.class)`: This is the magic of WebFlux. Instead of waiting 10 seconds for OpenAI to finish thinking, we open an HTTP stream and instantly yield every incoming token to the frontend, resulting in a fast, typewriter-like UI experience.

---

## 2. `CodeIndexingService.java` (The Vector Engine)

This service is the mathematical brain of the AI module. It chunks files, turns them into vectors, and stores them in Redis.

```java
    private static final int CHUNK_SIZE_CHARS = 2048;
    private static final int TOP_K_CHUNKS = 5;
    private final ReactiveRedisTemplate<String, Object> redisTemplate;
```
*   `CHUNK_SIZE_CHARS`: We cannot send a 10,000-line file to OpenAI's embedding model. We split files into 2048-character chunks.
*   `TOP_K_CHUNKS`: When a user asks a question, we only return the Top 5 most mathematically similar chunks to prevent blowing up the LLM token limit.

### Getting Embeddings

```java
    private Mono<List<Double>> getEmbedding(String text) {
        // ... build WebClient ...
        Map<String, Object> requestBody = Map.of(
                "input", text,
                "model", embeddingModel // text-embedding-3-small
        );

        return client.post().uri("/embeddings").bodyValue(requestBody).retrieve().bodyToMono(Map.class)
                .map(response -> {
                    List<Map<String, Object>> data = (List<Map<String, Object>>) response.get("data");
                    return (List<Double>) data.get(0).get("embedding"); // Returns a list of ~1536 float numbers
                });
    }
```
*   Calls OpenAI's embedding API. OpenAI takes the raw text (e.g., "Where is the login logic?") and returns an array of floating-point numbers (an embedding) that mathematically represents the *semantic meaning* of the text.

### Finding Relevant Chunks (Vector Search)

```java
    public Mono<List<CodeChunk>> findRelevantChunks(String projectId, String query) {
        return getEmbedding(query)
                .flatMap(queryEmbedding -> {
                    String pattern = "embedding:" + projectId + ":*";
                    return redisTemplate.keys(pattern)
                            .flatMap(key -> redisTemplate.opsForValue().get(key))
                            // ... deserialize ...
```
*   Step 1: Get the mathematical embedding vector for the user's chat message (`queryEmbedding`).
*   Step 2: Scan Redis for every single indexed code chunk belonging to this specific `projectId`.

```java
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
*   **The Math**: We take the list of all code chunks and sort them using `cosineSimilarity`.
*   `cosineSimilarity`: A mathematical formula that calculates the angle between two multi-dimensional vectors. If the angle is 0, the strings mean the exact same thing semantically.
*   We return the top 5 chunks with the highest similarity score.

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
```
*   This is the raw linear algebra implementation of Cosine Similarity calculated entirely in Java!
