package com.mutex.terminal.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "project_images")
@CompoundIndexes({
        @CompoundIndex(
                name = "tenant_project_image_status_created_idx_v2",
                def = "{'tenantId': 1, 'projectId': 1, 'status': 1, 'active': 1, 'createdAt': -1}")
})
public class ProjectImage {
    @Builder.Default
    private int active = 1;

    @Id
    private String id;

    private String tenantId;
    private String projectId;
    private String ownerId;
    private String imageTag;
    private String dockerImageId;
    private String sourceArchiveKey;
    private String dockerFilePath;
    private String revision;
    @JsonIgnore
    @ToString.Exclude
    private String encryptedEnvironmentFile;
    private String environmentRevision;

    @Builder.Default
    private String status = "BUILDING"; // BUILDING, READY, FAILED, RETIRED

    private String failureReason;

    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime updatedAt;
    private LocalDateTime readyAt;
    private LocalDateTime retiredAt;
}
