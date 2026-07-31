package com.mutex.ai.service;

import com.mongodb.client.result.DeleteResult;
import com.mongodb.client.result.UpdateResult;
import com.mutex.ai.model.ProjectEmbedding;
import com.mutex.project.model.Project;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.storage.R2StorageService;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CodeIndexingServiceTest {

    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private ProjectSessionRepository projectSessionRepository;
    @Mock
    private R2StorageService r2StorageService;
    @Mock
    private ReactiveMongoTemplate mongoTemplate;
    @Mock
    private MongoVectorIndexService mongoVectorIndexService;

    private CodeIndexingService codeIndexingService;

    @BeforeEach
    void setUp() {
        codeIndexingService = new CodeIndexingService(
                projectRepository,
                projectSessionRepository,
                r2StorageService,
                mongoTemplate,
                mongoVectorIndexService);
        ReflectionTestUtils.setField(
                codeIndexingService,
                "openRouterEmbeddingApiKey",
                "");
        ReflectionTestUtils.setField(
                codeIndexingService,
                "embeddingModel",
                "nvidia/nemotron-3-embed-1b:free");
        ReflectionTestUtils.setField(
                codeIndexingService,
                "embeddingIndexName",
                "project_embedding_vector_index");
    }

    @Test
    void marksIndexingFailedAndRemovesProjectEmbeddingsWhenKeyIsMissing() {
        Project project = Project.builder()
                .id("project-1")
                .tenantId("tenant-1")
                .projectArchiveKey("projects/project-1.zip")
                .indexingStatus("NONE")
                .build();
        when(projectRepository.findById("project-1"))
                .thenReturn(Mono.just(project));
        when(projectRepository.findByIdAndTenantId(
                "project-1",
                "tenant-1"))
                .thenReturn(Mono.just(project));
        when(mongoVectorIndexService.ensureCollectionIndexes())
                .thenReturn(Mono.empty());
        when(mongoTemplate.updateFirst(
                any(Query.class),
                any(Update.class),
                eq(Project.class)))
                .thenReturn(Mono.just(
                        UpdateResult.acknowledged(1, 1L, null)));
        when(mongoTemplate.remove(
                any(Query.class),
                eq(ProjectEmbedding.class)))
                .thenReturn(Mono.just(DeleteResult.acknowledged(3)));

        StepVerifier.create(codeIndexingService.indexProject("project-1"))
                .verifyComplete();

        verify(mongoTemplate, timeout(2_000).atLeast(2))
                .remove(any(Query.class), eq(ProjectEmbedding.class));
        verify(mongoTemplate, timeout(2_000).times(3))
                .updateFirst(
                        any(Query.class),
                        any(Update.class),
                        eq(Project.class));
        assertEquals("FAILED", project.getIndexingStatus());
        assertEquals(0, project.getIndexedChunkCount());
    }

    @Test
    void rejectsFalseCompletedStateWithoutPersistedMongoEmbeddings() {
        Project project = Project.builder()
                .id("project-1")
                .indexingStatus("COMPLETED")
                .indexedChunkCount(4)
                .build();
        when(mongoTemplate.findOne(
                any(Query.class),
                eq(ProjectEmbedding.class)))
                .thenReturn(Mono.empty());
        when(mongoTemplate.updateFirst(
                any(Query.class),
                any(Update.class),
                eq(Project.class)))
                .thenReturn(Mono.just(
                        UpdateResult.acknowledged(1, 1L, null)));

        StepVerifier.create(codeIndexingService.requireReadyIndex(project))
                .expectErrorMatches(error ->
                        error instanceof com.mutex.common.exception.ApiException
                                && error.getMessage().contains(
                                        "missing or unusable"))
                .verify();

        assertEquals("FAILED", project.getIndexingStatus());
        assertEquals(0, project.getIndexedChunkCount());
    }

    @Test
    void readinessMigratesLegacyVectorIndexWithoutReindexingProjectFiles() {
        Project project = Project.builder()
                .id("project-1")
                .tenantId("tenant-1")
                .indexingStatus("COMPLETED")
                .indexedChunkCount(4)
                .build();
        ProjectEmbedding stored = ProjectEmbedding.builder()
                .tenantId("tenant-1")
                .projectId("project-1")
                .content("class App {}")
                .embeddingModel("nvidia/nemotron-3-embed-1b:free")
                .fileEmbedding(List.of(0.25, 0.75))
                .build();
        when(mongoTemplate.findOne(
                any(Query.class),
                eq(ProjectEmbedding.class)))
                .thenReturn(Mono.just(stored));
        when(mongoVectorIndexService.ensureIndex(2))
                .thenReturn(Mono.empty());

        StepVerifier.create(codeIndexingService.requireReadyIndex(project))
                .verifyComplete();

        verify(mongoVectorIndexService).ensureIndex(2);
        verify(mongoTemplate, never()).updateFirst(
                any(Query.class),
                any(Update.class),
                eq(Project.class));
        assertEquals("COMPLETED", project.getIndexingStatus());
        assertEquals(4, project.getIndexedChunkCount());
    }

    @Test
    void readinessUsesProjectAndCurrentEmbeddingModelInMongoQuery() {
        Project project = Project.builder()
                .id("project-1")
                .indexingStatus("COMPLETED")
                .indexedChunkCount(1)
                .build();
        ProjectEmbedding stored = ProjectEmbedding.builder()
                .projectId("project-1")
                .content("class App {}")
                .embeddingModel("nvidia/nemotron-3-embed-1b:free")
                .fileEmbedding(List.of(0.25, 0.75))
                .build();
        when(mongoTemplate.findOne(
                any(Query.class),
                eq(ProjectEmbedding.class)))
                .thenReturn(Mono.just(stored));
        when(mongoVectorIndexService.isReady(2))
                .thenReturn(Mono.just(true));

        StepVerifier.create(codeIndexingService.hasReadyIndex(project))
                .expectNext(true)
                .verifyComplete();

        ArgumentCaptor<Query> queryCaptor =
                ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).findOne(
                queryCaptor.capture(),
                eq(ProjectEmbedding.class));
        Document query = queryCaptor.getValue().getQueryObject();
        assertEquals("project-1", query.getString("projectId"));
        assertEquals(
                "nvidia/nemotron-3-embed-1b:free",
                query.getString("embeddingModel"));
        assertTrue(query.containsKey("fileEmbedding.0"));
    }

    @Test
    void vectorSearchPreFiltersByProjectAndEmbeddingModel() {
        Document stage = CodeIndexingService.buildVectorSearchStage(
                "project_embedding_vector_index",
                "project-1",
                "nvidia/nemotron-3-embed-1b:free",
                List.of(0.25, 0.75));

        Document vectorSearch = stage.get(
                "$vectorSearch",
                Document.class);
        assertEquals(
                "project_embedding_vector_index",
                vectorSearch.getString("index"));
        assertEquals("fileEmbedding", vectorSearch.getString("path"));
        assertEquals(5, vectorSearch.getInteger("limit"));

        Document filter = vectorSearch.get("filter", Document.class);
        List<Document> conditions = filter.getList(
                "$and",
                Document.class);
        assertTrue(conditions.contains(
                new Document("projectId", "project-1")));
        assertTrue(conditions.contains(new Document(
                "embeddingModel",
                "nvidia/nemotron-3-embed-1b:free")));
    }

    @Test
    void contextWindowsStayInTheSameProjectModelAndFile() {
        ProjectEmbedding firstHit = ProjectEmbedding.builder()
                .projectId("project-1")
                .filePath("src/App.java")
                .chunkIndex(1)
                .embeddingModel("nvidia/nemotron-3-embed-1b:free")
                .build();
        ProjectEmbedding secondHit = ProjectEmbedding.builder()
                .projectId("project-1")
                .filePath("src/Worker.java")
                .chunkIndex(10)
                .embeddingModel("nvidia/nemotron-3-embed-1b:free")
                .build();

        Query query = CodeIndexingService.buildContextWindowQuery(
                "project-1",
                "nvidia/nemotron-3-embed-1b:free",
                List.of(firstHit, secondHit));

        List<Document> andConditions = query.getQueryObject().getList(
                "$and",
                Document.class);
        Document scope = andConditions.getFirst();
        assertEquals("project-1", scope.getString("projectId"));
        assertEquals(
                "nvidia/nemotron-3-embed-1b:free",
                scope.getString("embeddingModel"));

        List<Document> windows = andConditions.get(1).getList(
                "$or",
                Document.class);
        assertEquals(2, windows.size());
        assertChunkWindow(windows.get(0), "src/App.java", 0, 6);
        assertChunkWindow(windows.get(1), "src/Worker.java", 5, 15);
    }

    @Test
    void excludesEnvironmentAndCredentialFilesFromAiIndexing() {
        assertFalse(CodeIndexingService.isSafeForAiContext(".env"));
        assertFalse(CodeIndexingService.isSafeForAiContext(
                "config/.env.production"));
        assertFalse(CodeIndexingService.isSafeForAiContext(
                "certs/server.pem"));
        assertFalse(CodeIndexingService.isSafeForAiContext(
                "credentials.json"));
        assertFalse(CodeIndexingService.isSafeForAiContext(
                "src/node_modules/pkg/index.js"));
        assertFalse(CodeIndexingService.isSafeForAiContext(
                ".venv/lib/python3.11/site-packages/torch/__init__.py"));
        assertFalse(CodeIndexingService.isSafeForAiContext(
                "build/generated.js"));
        assertTrue(CodeIndexingService.isSafeForAiContext(
                "src/main/java/App.java"));
    }

    private static void assertChunkWindow(
            Document window,
            String filePath,
            int start,
            int end) {
        assertEquals(filePath, window.getString("filePath"));
        Document chunkIndex = window.get(
                "chunkIndex",
                Document.class);
        assertEquals(start, chunkIndex.getInteger("$gte"));
        assertEquals(end, chunkIndex.getInteger("$lte"));
    }
}
