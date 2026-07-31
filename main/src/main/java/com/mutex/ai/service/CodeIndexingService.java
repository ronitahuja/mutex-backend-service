package com.mutex.ai.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.mutex.ai.model.CodeChunk;
import com.mutex.ai.model.ProjectEmbedding;
import com.mutex.common.exception.ApiException;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectFile;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.storage.R2StorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;

@Service
@RequiredArgsConstructor
@Slf4j
public class CodeIndexingService {
    private static final int CHUNK_SIZE_CHARS = 2048;
    private static final int TOP_K_CHUNKS = 5;
    private static final int CONTEXT_CHUNKS_EACH_SIDE = 5;
    private static final int VECTOR_SEARCH_CANDIDATES = 100;
    private static final String OPENROUTER_APP_TITLE = "Mutex";
    
    private final ProjectRepository projectRepository;
    private final ProjectSessionRepository projectSessionRepository;
    private final R2StorageService r2StorageService;
    private final ReactiveMongoTemplate mongoTemplate;
    private final MongoVectorIndexService mongoVectorIndexService;
    private final ConcurrentMap<String, Mono<Void>> indexingJobs =
            new ConcurrentHashMap<>();

    @Value("${ai.openrouter.embedding-api-key:}")
    private String openRouterEmbeddingApiKey;

    @Value("${ai.openrouter.embedding-base-url:https://openrouter.ai/api/v1}")
    private String openRouterEmbeddingBaseUrl;

    @Value("${ai.openrouter.embedding-model:nvidia/nemotron-3-embed-1b:free}")
    private String embeddingModel;

    @Value("${ai.mongodb.embedding-index:project_embedding_vector_index}")
    private String embeddingIndexName;

    public Mono<Void> indexProject(String projectId) {
        return indexProject(projectId, null);
    }

    public Mono<Void> indexProject(
            String projectId,
            String tenantId) {
        return (tenantId == null || tenantId.isBlank()
                ? projectRepository.findById(projectId)
                : projectRepository.findByIdAndTenantId(
                        projectId,
                        tenantId))
                .flatMap(project -> {
                    project.setIndexingStatus("IN_PROGRESS");
                    project.setIndexedChunkCount(0);
                    return updateIndexingState(
                                    project.getTenantId(),
                                    project.getId(),
                                    "IN_PROGRESS",
                                    0)
                            .doOnSuccess(ignored -> enqueueBackground(
                                    projectId,
                                    "full project indexing",
                                    () -> updateIndexingState(
                                                    project.getTenantId(),
                                                    projectId,
                                                    "IN_PROGRESS",
                                                    0)
                                            .then(performIndexing(
                                                    projectId,
                                                    project.getTenantId()))))
                            .then();
                });
    }

    private synchronized void enqueueBackground(
            String projectId,
            String operation,
            Supplier<Mono<Void>> work) {
        Mono<Void> previous = indexingJobs.get(projectId);
        Mono<Void> next = (previous == null
                        ? Mono.<Void>empty()
                        : previous.onErrorResume(error -> Mono.empty()))
                .then(Mono.defer(work))
                .subscribeOn(Schedulers.boundedElastic())
                .cache();

        indexingJobs.put(projectId, next);
        next.doFinally(signal -> indexingJobs.remove(projectId, next))
                .subscribe(
                        ignored -> {
                        },
                        error -> log.error(
                                "Background {} failed for project {}",
                                operation,
                                projectId,
                                error),
                        () -> log.info(
                                "Background {} finished for project {}",
                                operation,
                                projectId));
    }

    private Mono<Void> performIndexing(
            String projectId,
            String tenantId) {
        return projectRepository.findByIdAndTenantId(projectId, tenantId)
                .switchIfEmpty(Mono.error(new IllegalStateException(
                        "The project no longer exists.")))
                .flatMap(project -> mongoVectorIndexService
                        .ensureCollectionIndexes()
                        .then(clearProjectIndex(tenantId, projectId))
                        .then(Mono.defer(() -> {
                    String archiveKey = project.getProjectArchiveKey();
                    if (archiveKey == null || archiveKey.isBlank()) {
                        return Mono.error(new IllegalStateException(
                                "No project archive is available to index."));
                    }
                    if (openRouterEmbeddingApiKey == null
                            || openRouterEmbeddingApiKey.isBlank()) {
                        return Mono.error(new IllegalStateException(
                                "OPENROUTER_API_KEY is not configured for embeddings."));
                    }

                    return r2StorageService.getZipFileTree(archiveKey)
                            .map(files -> files.stream()
                                    .filter(CodeIndexingService::isSafeForAiContext)
                                    .toList())
                            .filter(files -> !files.isEmpty())
                            .switchIfEmpty(Mono.error(new IllegalStateException(
                                    "The project archive has no safe text files to index.")))
                            .flatMapMany(Flux::fromIterable)
                            .flatMap(filePath -> r2StorageService
                                    .getZipFileContent(archiveKey, filePath)
                                    .filter(content -> !content.trim().isEmpty())
                                    .flatMapMany(content -> {
                                        ProjectFile file = ProjectFile.builder()
                                                .path(filePath)
                                                .content(content)
                                                .isDirectory(false)
                                                .build();
                                        return indexFile(
                                                tenantId,
                                                projectId,
                                                file);
                                    }), 4)
                            .reduce(0L, Long::sum)
                            .flatMap(indexedChunks -> {
                                if (indexedChunks <= 0) {
                                    return Mono.error(new IllegalStateException(
                                            "No usable semantic chunks were created."));
                                }
                                return firstUsableEmbedding(
                                                tenantId,
                                                projectId)
                                        .switchIfEmpty(Mono.error(
                                                new IllegalStateException(
                                                        "No usable MongoDB embedding was stored.")))
                                        .flatMap(stored ->
                                                mongoVectorIndexService.ensureIndex(
                                                        stored.getFileEmbedding().size()))
                                        .then(markIndexingCompleted(
                                                project,
                                                indexedChunks));
                            });
                        }))
                        .onErrorResume(error ->
                                markIndexingFailed(project, error)));
    }

    private Mono<Void> markIndexingCompleted(Project project, long indexedChunks) {
        project.setIndexingStatus("COMPLETED");
        project.setIndexedChunkCount(indexedChunks);
        return updateIndexingState(
                project.getTenantId(),
                project.getId(),
                "COMPLETED",
                indexedChunks);
    }

    private Mono<Void> markIndexingFailed(Project project, Throwable error) {
        log.error("Indexing error for project {}: {}", project.getId(), error.getMessage());
        project.setIndexingStatus("FAILED");
        project.setIndexedChunkCount(0);
        return clearProjectIndex(
                        project.getTenantId(),
                        project.getId())
                .then(updateIndexingState(
                        project.getTenantId(),
                        project.getId(),
                        "FAILED",
                        0));
    }

    private Mono<Void> updateIndexingState(
            String tenantId,
            String projectId,
            String status,
            long indexedChunkCount) {
        return mongoTemplate.updateFirst(
                        Query.query(Criteria.where("_id").is(projectId)
                                .and("tenantId").is(tenantId)
                                .and("active").is(1)),
                        Update.update("indexingStatus", status)
                                .set("indexedChunkCount", indexedChunkCount)
                                .set("updatedAt", java.time.LocalDateTime.now()),
                        Project.class)
                .then();
    }

    private Flux<Long> indexFile(
            String tenantId,
            String projectId,
            ProjectFile file) {
        List<String> chunks = chunkContent(file.getContent());
        return Flux.range(0, chunks.size())
                .flatMap(i -> {
                    String chunk = chunks.get(i);
                    return getEmbedding(chunk)
                            .flatMap(embedding -> {
                                if (embedding == null || embedding.isEmpty()) {
                                    return Mono.error(new IllegalStateException(
                                            "The embedding provider returned an empty vector."));
                                }
                                ProjectEmbedding projectEmbedding =
                                        ProjectEmbedding.builder()
                                        .tenantId(tenantId)
                                        .projectId(projectId)
                                        .fileName(fileName(file.getPath()))
                                        .filePath(file.getPath())
                                        .chunkIndex(i)
                                        .content(chunk)
                                        .embeddingModel(embeddingModel)
                                        .fileEmbedding(embedding)
                                        .build();
                                return mongoTemplate.insert(projectEmbedding)
                                        .thenReturn(1L);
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

    private Mono<List<Double>> getEmbedding(String text) {
        WebClient client = WebClient.builder()
                .defaultHeader(
                        HttpHeaders.AUTHORIZATION,
                        "Bearer " + openRouterEmbeddingApiKey)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader("X-Title", OPENROUTER_APP_TITLE)
                .build();

        Map<String, Object> body = new HashMap<>();
        body.put("model", embeddingModel);
        body.put("input", text);
        body.put("encoding_format", "float");

        return client.post()
                .uri(normalizedEmbeddingBaseUrl() + "/embeddings")
                .bodyValue(body)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .map(this::readEmbedding);
    }

    private List<Double> readEmbedding(JsonNode response) {
        JsonNode embedding = response.path("data").path(0).path("embedding");
        if (!embedding.isArray() || embedding.isEmpty()) {
            throw new IllegalStateException(
                    "The embedding provider returned no usable vector.");
        }

        List<Double> vector = new ArrayList<>(embedding.size());
        embedding.forEach(value -> {
            if (!value.isNumber()) {
                throw new IllegalStateException(
                        "The embedding provider returned an invalid vector.");
            }
            vector.add(value.doubleValue());
        });
        return vector;
    }

    public Mono<Void> requireReadyIndex(Project project) {
        if (!"COMPLETED".equals(project.getIndexingStatus())
                || project.getIndexedChunkCount() <= 0) {
            String message = "IN_PROGRESS".equals(project.getIndexingStatus())
                    ? "Project indexing is still in progress. Please wait before inviting candidates."
                    : "A usable code index is required before candidates can be invited. Save or retry project preparation.";
            return Mono.error(ApiException.badRequest(message));
        }

        return firstUsableEmbedding(
                        project.getTenantId(),
                        project.getId())
                .onErrorMap(error -> error instanceof ApiException
                                ? error
                                : new ApiException(
                                        "Project index availability could not be verified. Please try again.",
                                        HttpStatus.SERVICE_UNAVAILABLE))
                .switchIfEmpty(Mono.defer(() -> {
                    project.setIndexingStatus("FAILED");
                    project.setIndexedChunkCount(0);
                    return updateIndexingState(
                                    project.getTenantId(),
                                    project.getId(),
                                    "FAILED",
                                    0)
                            .then(Mono.error(ApiException.badRequest(
                                    "The project code index is missing or unusable. Retry project preparation before inviting candidates.")));
                }))
                .flatMap(stored -> mongoVectorIndexService
                        .ensureIndex(stored.getFileEmbedding().size())
                        .onErrorMap(error -> error instanceof ApiException
                                ? error
                                : new ApiException(
                                        "Project index availability could not be verified. Please try again.",
                                        HttpStatus.SERVICE_UNAVAILABLE)));
    }

    /**
     * Verifies both the persisted indexing state and the actual semantic index.
     * Candidate authorization uses this method so a stale COMPLETED flag cannot
     * grant access after MongoDB embedding data has disappeared.
     */
    public Mono<Boolean> hasReadyIndex(Project project) {
        if (project == null
                || project.getId() == null
                || project.getId().isBlank()
                || !"COMPLETED".equals(project.getIndexingStatus())
                || project.getIndexedChunkCount() <= 0) {
            return Mono.just(false);
        }
        return hasUsableIndex(project.getTenantId(), project.getId());
    }

    private Mono<Boolean> hasUsableIndex(
            String tenantId,
            String projectId) {
        return firstUsableEmbedding(tenantId, projectId)
                .flatMap(stored -> mongoVectorIndexService.isReady(
                        stored.getFileEmbedding().size()))
                .defaultIfEmpty(false);
    }

    private Mono<ProjectEmbedding> firstUsableEmbedding(
            String tenantId,
            String projectId) {
        Query query = usableEmbeddingQuery(tenantId, projectId);
        query.limit(1);
        return mongoTemplate.findOne(query, ProjectEmbedding.class);
    }

    private Query usableEmbeddingQuery(
            String tenantId,
            String projectId) {
        return Query.query(Criteria.where("tenantId").is(tenantId)
                .and("projectId").is(projectId)
                .and("embeddingModel").is(embeddingModel)
                .and("content").nin(null, "")
                .and("fileEmbedding.0").exists(true));
    }

    private Mono<Void> clearProjectIndex(
            String tenantId,
            String projectId) {
        return mongoTemplate.remove(
                        Query.query(Criteria.where("tenantId").is(tenantId)
                                .and("projectId").is(projectId)),
                        ProjectEmbedding.class)
                .then();
    }

    private String normalizedEmbeddingBaseUrl() {
        return openRouterEmbeddingBaseUrl.endsWith("/")
                ? openRouterEmbeddingBaseUrl.substring(
                        0,
                        openRouterEmbeddingBaseUrl.length() - 1)
                : openRouterEmbeddingBaseUrl;
    }

    private static String fileName(String filePath) {
        String normalized = filePath == null
                ? ""
                : filePath.replace('\\', '/');
        int separator = normalized.lastIndexOf('/');
        return separator >= 0
                ? normalized.substring(separator + 1)
                : normalized;
    }

    static boolean isSafeForAiContext(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        String normalized = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        String[] segments = normalized.split("/");
        for (String segment : segments) {
            if (segment.equals(".git")
                    || segment.equals("node_modules")
                    || segment.equals(".venv")
                    || segment.equals("venv")
                    || segment.equals("env")
                    || segment.equals("__pycache__")
                    || segment.equals(".pytest_cache")
                    || segment.equals(".mypy_cache")
                    || segment.equals(".ruff_cache")
                    || segment.equals("dist")
                    || segment.equals("build")
                    || segment.equals("target")
                    || segment.equals("coverage")
                    || segment.equals(".idea")
                    || segment.equals(".vscode")
                    || segment.equals("__macosx")) {
                return false;
            }
        }

        String filename = segments[segments.length - 1];
        if (filename.equals(".env")
                || filename.startsWith(".env.")
                || filename.equals(".npmrc")
                || filename.equals(".pypirc")
                || filename.equals(".netrc")
                || filename.equals("credentials")
                || filename.startsWith("credentials.")
                || filename.equals("secret")
                || filename.startsWith("secret.")
                || filename.equals("secrets")
                || filename.startsWith("secrets.")
                || filename.equals("id_rsa")
                || filename.equals("id_dsa")
                || filename.equals("id_ecdsa")
                || filename.equals("id_ed25519")) {
            return false;
        }
        return !(filename.endsWith(".pem")
                || filename.endsWith(".key")
                || filename.endsWith(".p12")
                || filename.endsWith(".pfx")
                || filename.endsWith(".jks")
                || filename.endsWith(".keystore"));
    }

    public Mono<List<CodeChunk>> findRelevantChunks(
            String projectSessionId,
            String query) {
        return findRelevantChunks(projectSessionId, null, query);
    }

    public Mono<List<CodeChunk>> findRelevantChunks(
            String projectSessionId,
            String tenantId,
            String query) {
        if (query == null || query.isBlank()) {
            return Mono.just(List.of());
        }
        Mono<com.mutex.project.model.ProjectSession> sessionLookup =
                tenantId == null
                        ? projectSessionRepository.findById(projectSessionId)
                        : projectSessionRepository.findByIdAndTenantId(
                                projectSessionId,
                                tenantId);
        return sessionLookup
                .flatMap(session -> {
                    // Retrieval must use the same system model and credential as
                    // indexing. Project-scoped chat credentials never enter this path.
                    if (openRouterEmbeddingApiKey == null
                            || openRouterEmbeddingApiKey.isBlank()) {
                        return Mono.just(List.<CodeChunk>of());
                    }
                    return getEmbedding(query)
                            .flatMap(queryEmbedding -> {
                                if (queryEmbedding.isEmpty()) {
                                    return Mono.just(List.<CodeChunk>of());
                                }
                                Aggregation aggregation = Aggregation.newAggregation(
                                        Aggregation.stage(buildVectorSearchStage(
                                                embeddingIndexName,
                                                session.getTenantId(),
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
                                                session.getTenantId(),
                                                session.getProjectId(),
                                                hits));
                            });
                })
                .onErrorMap(error -> error instanceof ApiException
                        ? error
                        : ApiException.badGateway(
                                "Project code search is temporarily unavailable."));
    }

    static Document buildVectorSearchStage(
            String indexName,
            String projectId,
            String model,
            List<Double> queryEmbedding) {
        return buildVectorSearchStage(
                indexName,
                null,
                projectId,
                model,
                queryEmbedding);
    }

    static Document buildVectorSearchStage(
            String indexName,
            String tenantId,
            String projectId,
            String model,
            List<Double> queryEmbedding) {
        Document projectFilter = new Document(
                "projectId",
                projectId);
        Document modelFilter = new Document(
                "embeddingModel",
                model);
        List<Document> filters = new ArrayList<>();
        if (tenantId != null && !tenantId.isBlank()) {
            filters.add(new Document("tenantId", tenantId));
        }
        filters.add(projectFilter);
        filters.add(modelFilter);
        Document filter = new Document("$and", filters);
        Document vectorSearch = new Document("index", indexName)
                .append("path", "fileEmbedding")
                .append("queryVector", queryEmbedding)
                .append("numCandidates", VECTOR_SEARCH_CANDIDATES)
                .append("limit", TOP_K_CHUNKS)
                .append("filter", filter);
        return new Document("$vectorSearch", vectorSearch);
    }

    private Mono<List<CodeChunk>> expandContextWindows(
            String tenantId,
            String projectId,
            List<ProjectEmbedding> hits) {
        List<ProjectEmbedding> validHits = hits.stream()
                .filter(hit -> hit.getFilePath() != null
                        && !hit.getFilePath().isBlank())
                .toList();
        if (validHits.isEmpty()) {
            return Mono.just(List.of());
        }

        Map<String, Integer> filePriority = new LinkedHashMap<>();
        validHits.forEach(hit -> filePriority.putIfAbsent(
                hit.getFilePath(),
                filePriority.size()));

        return mongoTemplate.find(
                        buildContextWindowQuery(
                                tenantId,
                                projectId,
                                embeddingModel,
                                validHits),
                        ProjectEmbedding.class)
                .collectList()
                .map(chunks -> chunks.stream()
                        .sorted(Comparator
                                .comparingInt((ProjectEmbedding chunk) ->
                                        filePriority.getOrDefault(
                                                chunk.getFilePath(),
                                                Integer.MAX_VALUE))
                                .thenComparing(
                                        ProjectEmbedding::getFilePath)
                                .thenComparingInt(
                                        ProjectEmbedding::getChunkIndex))
                        .map(CodeIndexingService::toCodeChunk)
                        .toList());
    }

    static Query buildContextWindowQuery(
            String projectId,
            String model,
            List<ProjectEmbedding> hits) {
        return buildContextWindowQuery(
                null,
                projectId,
                model,
                hits);
    }

    static Query buildContextWindowQuery(
            String tenantId,
            String projectId,
            String model,
            List<ProjectEmbedding> hits) {
        List<Criteria> windows = hits.stream()
                .filter(hit -> hit.getFilePath() != null
                        && !hit.getFilePath().isBlank())
                .map(hit -> Criteria.where("filePath")
                        .is(hit.getFilePath())
                        .and("chunkIndex")
                        .gte(Math.max(
                                0,
                                hit.getChunkIndex()
                                        - CONTEXT_CHUNKS_EACH_SIDE))
                        .lte(hit.getChunkIndex()
                                + CONTEXT_CHUNKS_EACH_SIDE))
                .toList();
        if (windows.isEmpty()) {
            throw new IllegalArgumentException(
                    "At least one stored code chunk is required");
        }

        Criteria projectScope = Criteria.where("projectId").is(projectId)
                .and("embeddingModel")
                .is(model)
                .and("content")
                .nin(null, "")
                .and("fileEmbedding.0")
                .exists(true);
        if (tenantId != null && !tenantId.isBlank()) {
            projectScope.and("tenantId").is(tenantId);
        }
        Criteria contextWindows = new Criteria().orOperator(windows);
        return Query.query(new Criteria().andOperator(
                projectScope,
                contextWindows));
    }

    private static CodeChunk toCodeChunk(ProjectEmbedding stored) {
        return CodeChunk.builder()
                .filePath(stored.getFilePath())
                .chunkIndex(stored.getChunkIndex())
                .content(stored.getContent())
                .embeddingModel(stored.getEmbeddingModel())
                .embedding(stored.getFileEmbedding())
                .build();
    }

}
