package com.mutex.project.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "project_sessions")
@CompoundIndex(
        name = "project_session_tenant_candidate_idx",
        def = "{'tenantId': 1, 'candidateEmail': 1, 'active': 1, 'createdAt': -1}")
public class ProjectSession {
    @Builder.Default
    private int active = 1;
    @Id
    private String id;
    @Indexed
    private String tenantId;
    private String candidateEmail;
    private String projectId;
    @Builder.Default
    private String status = "ACTIVE"; // ACTIVE, SUBMITTED, COMPLETED, EXPIRED

    @Builder.Default
    private long elapsedSeconds = 0; // timer
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
    @Builder.Default
    private LocalDateTime updatedAt = LocalDateTime.now();
    private LocalDateTime submittedAt;
    private LocalDateTime lastSubmissionAt;
    private Integer lastSubmissionPassedTests;
    private Integer lastSubmissionTotalTests;
    private Long lastSubmissionElapsedSeconds;
    private LocalDateTime accessStartedAt;
    private LocalDateTime expiresAt;
}
