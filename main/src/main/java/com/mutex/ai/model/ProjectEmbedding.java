package com.mutex.ai.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = ProjectEmbedding.COLLECTION)
@CompoundIndexes({
        @CompoundIndex(
                name = "uq_tenant_project_embedding_chunk_v2",
                def = "{'tenantId': 1, 'projectId': 1, 'filePath': 1, 'chunkIndex': 1, 'embeddingModel': 1}",
                unique = true),
        @CompoundIndex(
                name = "idx_tenant_project_embedding_readiness_v2",
                def = "{'tenantId': 1, 'projectId': 1, 'embeddingModel': 1}")
})
public class ProjectEmbedding {
    public static final String COLLECTION = "project_embeddings";

    @Id
    private String id;
    private String tenantId;
    private String projectId;
    private String fileName;
    private String filePath;
    private int chunkIndex;
    private String content;
    private String embeddingModel;
    private List<Double> fileEmbedding;
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
}
