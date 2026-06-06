package com.mutex.ai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mutex.ai.model.CodeChunk;
import com.mutex.project.model.ProjectFile;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectSessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class CodeIndexingService {
    private static final int MAX_SMALL_PROJECT_BYTES = 50 * 1024; // 50KB
    private static final int CHUNK_SIZE_CHARS = 2048;
    private static final int TOP_K_CHUNKS = 5;
    private final ReactiveRedisTemplate<String, Object> redisTemplate;
    private final ProjectSessionRepository projectSessionRepository;
    private final ObjectMapper objectMapper;
    @Value("${ai.openai.api-key:}")
    private String openAiApiKey;

    @Value("${ai.openai.base-url:https://api.openai.com/v1}")
    private String openAiBaseUrl;

    @Value("${ai.openai.embedding-model:text-embedding-3-small}")
    private String embeddingModel;

    public Mono<Void> indexProject(String projectId) {
        return projectSessionRepository.findById(projectId)
                .flatMap(project -> {
                    long totalBytes = 0; // TODO: Fetch file metadata from S3

                    if (totalBytes <= MAX_SMALL_PROJECT_BYTES) {
                        log.debug("Small project {}, skipping embedding indexing", projectId);
                        return Mono.empty();
                    }

                    if (openAiApiKey == null || openAiApiKey.isEmpty()) {
                        log.warn("OpenAI API key not configured, skipping indexing");
                        return Mono.empty();
                    }

                    return Mono.<Void>empty();
                })
                .doOnSuccess(v -> log.info("Project {} indexed successfully", projectId))
                .doOnError(e -> log.error("Failed to index project {}: {}", projectId, e.getMessage()));
    }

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
                                try {
                                    String json = objectMapper.writeValueAsString(codeChunk);
                                    return redisTemplate.opsForValue()
                                            .set(key, json, Duration.ofHours(24))
                                            .then();
                                } catch (Exception e) {
                                    return Mono.error(e);
                                }
                            });
                });
    }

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

    @SuppressWarnings("unchecked")
    private Mono<List<Double>> getEmbedding(String text) {
        WebClient client = WebClient.builder()
                .baseUrl(openAiBaseUrl)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + openAiApiKey)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();

        Map<String, Object> requestBody = Map.of(
                "input", text,
                "model", embeddingModel
        );

        return client.post()
                .uri("/embeddings")
                .bodyValue(requestBody)
                .retrieve()
                .bodyToMono(Map.class)
                .map(response -> {
                    List<Map<String, Object>> data = (List<Map<String, Object>>) response.get("data");
                    return (List<Double>) data.get(0).get("embedding");
                })
                .onErrorReturn(new ArrayList<>());
    }

    public Mono<List<CodeChunk>> findRelevantChunks(String projectId, String query) {
        if (openAiApiKey == null || openAiApiKey.isEmpty()) {
            return Mono.just(List.of());
        }
        return getEmbedding(query)
                .flatMap(queryEmbedding -> {
                    if (queryEmbedding.isEmpty()) return Mono.just(List.of());
                    String pattern = "embedding:" + projectId + ":*";
                    return redisTemplate.keys(pattern)
                            .flatMap(key -> redisTemplate.opsForValue().get(key))
                            .flatMap(obj -> {
                                try {
                                    CodeChunk chunk = objectMapper.convertValue(obj, CodeChunk.class);
                                    return Flux.just(chunk);
                                } catch (Exception e) {
                                    return Flux.empty();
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
    }

    private double cosineSimilarity(List<Double> a, List<Double> b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty() || a.size() != b.size()) return 0;
        double dot = 0, normA = 0, normB = 0;
        for (int i = 0; i < a.size(); i++) {
            dot += a.get(i) * b.get(i);
            normA += a.get(i) * a.get(i);
            normB += b.get(i) * b.get(i);
        }
        if (normA == 0 || normB == 0) return 0;
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    public String buildFileTree(ProjectSession project) {
        return "Project file structure:\n- (Not loaded)";
    }

    public String buildAllFilesContext(ProjectSession project) {
        return "";
    }
}
