package com.mutex.project.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "projects")
@CompoundIndex(
        name = "project_tenant_owner_active_idx",
        def = "{'tenantId': 1, 'ownerId': 1, 'active': 1, 'updatedAt': -1}")
public class Project {
    @Builder.Default
    private int active = 1;
    @Id
    private String id;

    @Indexed
    private String tenantId;

    // Every challenge is recruiter-owned and candidate access is invitation-only.
    private String ownerId;

    @Builder.Default
    private String indexingStatus = "NONE";

    @Builder.Default
    private long indexedChunkCount = 0;

    @Builder.Default
    private String imageStatus = "NONE"; // NONE, BUILDING, READY, FAILED
    private String currentImageId;

    // Core details
    private String name;
    private String description;
    private String readme;
    private String difficulty; // EASY, MEDIUM, HARD
    private List<String> tags; // ["frontend", "react", "javascript"]
    private List<String> languages; // ["JavaScript", "Python"]
    private String category; // frontend, backend, fullstack
    private String projectArchiveKey;

    // Execution details
    private Map<String, Object> testCases; // JSON test cases
    @Builder.Default
    private String dockerFilePath = "Dockerfile"; // Path to Dockerfile within the zip
    @JsonIgnore
    @ToString.Exclude
    @Field("env")
    private String encryptedEnvironmentFile;
    @JsonIgnore
    private String environmentRevision;
    @Builder.Default
    private boolean environmentConfigured = false;
    private int estimatedMinutes;
    
    // LLM Configurations
    private List<LlmOption> llmOptions;

    // Metadata
    @Builder.Default
    private String status = "ACTIVE"; // DRAFT, ACTIVE, ARCHIVED (primarily for recruiters)
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
    @Builder.Default
    private LocalDateTime updatedAt = LocalDateTime.now();
}
