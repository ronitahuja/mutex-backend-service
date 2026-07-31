package com.mutex.ai.service;

import com.mutex.ai.model.ProjectEmbedding;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Service
@RequiredArgsConstructor
@Slf4j
public class MongoVectorIndexService {
    private static final Duration INDEX_POLL_INTERVAL = Duration.ofSeconds(2);
    private static final Duration INDEX_READY_TIMEOUT = Duration.ofMinutes(3);

    private final ReactiveMongoTemplate mongoTemplate;
    private final ConcurrentMap<Integer, Mono<Void>> readinessJobs =
            new ConcurrentHashMap<>();

    @Value("${ai.mongodb.embedding-index:project_embedding_vector_index}")
    private String indexName;

    public Mono<Void> ensureCollectionIndexes() {
        return mongoTemplate.indexOps(ProjectEmbedding.class)
                .ensureIndex(new Index()
                        .named("uq_tenant_project_embedding_chunk_v2")
                        .on("tenantId", Sort.Direction.ASC)
                        .on("projectId", Sort.Direction.ASC)
                        .on("filePath", Sort.Direction.ASC)
                        .on("chunkIndex", Sort.Direction.ASC)
                        .on("embeddingModel", Sort.Direction.ASC)
                        .unique())
                .then(mongoTemplate.indexOps(ProjectEmbedding.class)
                        .ensureIndex(new Index()
                                .named("idx_tenant_project_embedding_readiness_v2")
                                .on("tenantId", Sort.Direction.ASC)
                                .on("projectId", Sort.Direction.ASC)
                                .on("embeddingModel", Sort.Direction.ASC)))
                .then();
    }

    /**
     * Creates or updates the single Atlas Vector Search index used by every
     * project embedding. The projectId and embeddingModel fields are declared
     * as filter fields so semantic retrieval is always pre-filtered in MongoDB.
     */
    public Mono<Void> ensureIndex(int dimensions) {
        if (dimensions <= 0 || dimensions > 8192) {
            return Mono.error(new IllegalArgumentException(
                    "Embedding dimensions must be between 1 and 8192."));
        }

        Mono<Void> existing = readinessJobs.get(dimensions);
        if (existing != null) {
            return existing;
        }

        Mono<Void> created = ensureIndexDefinition(dimensions)
                .then(waitUntilQueryable(dimensions))
                .doOnSuccess(ignored -> log.info(
                        "MongoDB vector index {} is ready with {} dimensions",
                        indexName,
                        dimensions))
                .doOnError(error -> readinessJobs.remove(dimensions))
                .cache();
        Mono<Void> raced = readinessJobs.putIfAbsent(dimensions, created);
        return raced != null ? raced : created;
    }

    public Mono<Boolean> isReady(int dimensions) {
        if (dimensions <= 0 || dimensions > 8192) {
            return Mono.just(false);
        }
        return findIndex()
                .map(index -> isQueryable(index)
                        && definitionMatches(index, dimensions))
                .defaultIfEmpty(false);
    }

    private Mono<Void> ensureIndexDefinition(int dimensions) {
        Document definition = buildDefinition(dimensions);
        return findIndex()
                .flatMap(existing -> definitionMatches(existing, dimensions)
                        ? Mono.just(indexName)
                        : updateIndex(definition).thenReturn(indexName))
                .switchIfEmpty(createIndex(definition).thenReturn(indexName))
                .then();
    }

    private Mono<Document> findIndex() {
        return mongoTemplate.getCollection(ProjectEmbedding.COLLECTION)
                .flatMapMany(collection -> Flux.from(collection.listSearchIndexes()))
                .filter(index -> indexName.equals(index.getString("name")))
                .next();
    }

    private Mono<Document> createIndex(Document definition) {
        Document command = new Document(
                "createSearchIndexes",
                ProjectEmbedding.COLLECTION)
                .append("indexes", List.of(new Document("name", indexName)
                        .append("type", "vectorSearch")
                        .append("definition", definition)));
        return mongoTemplate.executeCommand(command)
                .doOnSuccess(ignored -> log.info(
                        "Creating MongoDB vector index {}",
                        indexName));
    }

    private Mono<Document> updateIndex(Document definition) {
        Document command = new Document(
                "updateSearchIndex",
                ProjectEmbedding.COLLECTION)
                .append("name", indexName)
                .append("definition", definition);
        return mongoTemplate.executeCommand(command)
                .doOnSuccess(ignored -> log.info(
                        "Updating MongoDB vector index {}",
                        indexName));
    }

    private Mono<Void> waitUntilQueryable(int dimensions) {
        return Flux.interval(Duration.ZERO, INDEX_POLL_INTERVAL)
                .concatMap(ignored -> findIndex())
                .filter(index -> isQueryable(index)
                        && definitionMatches(index, dimensions))
                .next()
                .timeout(
                        INDEX_READY_TIMEOUT,
                        Mono.error(new IllegalStateException(
                                "MongoDB vector index did not become ready in time.")))
                .then();
    }

    static Document buildDefinition(int dimensions) {
        return new Document("fields", List.of(
                new Document("type", "vector")
                        .append("path", "fileEmbedding")
                        .append("numDimensions", dimensions)
                        .append("similarity", "cosine"),
                new Document("type", "filter")
                        .append("path", "tenantId"),
                new Document("type", "filter")
                        .append("path", "projectId"),
                new Document("type", "filter")
                        .append("path", "embeddingModel")));
    }

    static boolean definitionMatches(
            Document index,
            int dimensions) {
        Document definition = index.get("latestDefinition", Document.class);
        if (definition == null) {
            definition = index.get("definition", Document.class);
        }
        if (definition == null) {
            return false;
        }

        List<?> fields = definition.getList("fields", Object.class, List.of());
        boolean vectorField = fields.stream()
                .filter(Document.class::isInstance)
                .map(Document.class::cast)
                .anyMatch(field -> "vector".equals(field.getString("type"))
                        && "fileEmbedding".equals(field.getString("path"))
                        && numberEquals(
                                field.get("numDimensions"),
                                dimensions)
                        && "cosine".equals(field.getString("similarity")));
        boolean projectFilter = hasFilter(fields, "projectId");
        boolean modelFilter = hasFilter(fields, "embeddingModel");
        boolean tenantFilter = hasFilter(fields, "tenantId");
        return vectorField
                && tenantFilter
                && projectFilter
                && modelFilter;
    }

    private static boolean hasFilter(List<?> fields, String path) {
        return fields.stream()
                .filter(Document.class::isInstance)
                .map(Document.class::cast)
                .anyMatch(field -> "filter".equals(field.getString("type"))
                        && path.equals(field.getString("path")));
    }

    private static boolean numberEquals(Object value, int expected) {
        return value instanceof Number number
                && number.intValue() == expected;
    }

    private static boolean isQueryable(Document index) {
        return Boolean.TRUE.equals(index.getBoolean("queryable"))
                || "READY".equalsIgnoreCase(index.getString("status"));
    }
}
