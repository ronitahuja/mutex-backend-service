package com.mutex.ai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mutex.ai.model.CodeChunk;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectFile;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.config.LocalStorageService;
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
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
                })
                .onErrorReturn(new ArrayList<>());
    }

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
